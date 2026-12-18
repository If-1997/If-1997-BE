package com.if1997.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.util.UriComponentsBuilder;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.auth.LoginProvider;
import com.if1997.contract.auth.SocialIdentityClient;
import com.if1997.contract.member.MemberOperationGuard;
import com.if1997.domain.auth.config.AuthProperties;
import com.if1997.domain.auth.controller.SocialLoginController;
import com.if1997.domain.auth.security.AuthCookie;
import com.if1997.domain.auth.security.JwtService;
import com.if1997.domain.game.service.MutableClock;
import com.if1997.domain.member.service.MemberService;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

@SpringBootTest
@ActiveProfiles("test")
class SocialLoginTest {
	@Autowired MemberService members;
	@Autowired JwtService jwt;
	private final MutableClock clock = new MutableClock(Instant.now());
	@Autowired MemberOperationGuard guard;
	@Autowired AccountVerificationService verification;
	private LoginFlows flows;
	private MockMvc mvc;
	private final SocialIdentityClient client = mock(SocialIdentityClient.class);

	@BeforeEach
	void setup() {
		when(client.authorize(any(), any(), any())).thenAnswer(call ->
				URI.create("https://example.test/login?state=" + call.getArgument(1) + "&nonce=" + call.getArgument(2)));
		when(client.accountId(any(), any(), any(), any())).thenReturn("750075");
		flows = new LoginFlows(clock, new AuthProperties("", false, Duration.ofDays(1), 10, 10, 1), new SimpleMeterRegistry());
		var service = new SocialLoginService(client, members, members, jwt, flows, new LoginRateLimiter(clock),
				verification, guard);
		mvc = MockMvcBuilders.standaloneSetup(new SocialLoginController(service)).build();
	}

	private record Flow(Cookie browser, String state, String nonce) {
	}

	private Flow login(String name) throws Exception {
		var response = mvc.perform(get("/api/auth/" + name + "/login")
						.param("remember", "true")).andExpect(status().isFound()).andReturn().getResponse();
		assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).contains("Max-Age=300", "HttpOnly", "SameSite=Lax");
		var params = UriComponentsBuilder.fromUriString(response.getRedirectedUrl()).build().getQueryParams();
		return new Flow(response.getCookie(LoginFlows.COOKIE),
				params.getFirst("state"), params.getFirst("nonce"));
	}

	private void finish(String name, Flow flow) throws Exception {
		var prompt = mvc.perform(get("/api/auth/" + name + "/callback").cookie(flow.browser())
						.param("state", flow.state()).param("code", "test-code"))
				.andExpect(redirectedUrl("/enter?signup=" + name)).andReturn().getResponse();
		var signup = prompt.getCookie(LoginFlows.COOKIE);
		assertThat(signup.getValue()).isNotEqualTo(flow.browser().getValue());
		assertThat(prompt.getCookie(AuthCookie.NAME)).isNull();
		String path = "/api/auth/" + name + "/signup";
		mvc.perform(post(path).cookie(signup))
				.andExpect(redirectedUrl("/enter?signup=" + name + "&loginError=NICKNAME_REQUIRED"));
		var result = mvc.perform(post(path).cookie(signup).param("nickname", "기록" + name))
				.andExpect(redirectedUrl("/enter")).andReturn().getResponse();
		mvc.perform(post(path).cookie(signup).param("nickname", "다른이름"))
				.andExpect(redirectedUrl("/enter?loginError=INVALID_STATE"));
		assertThat(result.getHeader(HttpHeaders.SET_COOKIE)).contains("HttpOnly", "Max-Age=86400");
		var user = jwt.parse(result.getCookie(AuthCookie.NAME).getValue()).orElseThrow();
		assertThat(user.nickname()).isEqualTo("기록" + name);
		assertThat(user).isEqualTo(members.findOrCreate(LoginFlows.provider(name), "750075", null));


		var again = login(name);
		var returning = mvc.perform(get("/api/auth/" + name + "/callback").cookie(again.browser())
						.param("state", again.state()).param("code", "second-code"))
				.andExpect(redirectedUrl("/enter")).andReturn().getResponse();
		assertThat(jwt.parse(returning.getCookie(AuthCookie.NAME).getValue())).contains(user);

	}



	@Test
	@DisplayName("토큰 교환 중 로그아웃하면 이전 콜백으로 회원 쿠키와 가입 쿠키를 발급하지 않는다")
	void cancelledCallbackCannotIssueLoginOrSignupCookies() throws Exception {
		members.findOrCreate(LoginProvider.NAVER, "cancel-existing", "기존회원");
		for (String key : new String[] { "cancel-existing", "cancel-new" }) {
			var flow = login("naver");
			when(client.accountId(any(), any(), any(), any())).thenAnswer(call -> {
				flows.cancel(flow.browser().getValue());
				return key;
			});
			var response = mvc.perform(get("/api/auth/naver/callback").cookie(flow.browser())
							.param("state", flow.state()).param("code", "test-code"))
					.andExpect(redirectedUrl("/enter?loginError=INVALID_STATE")).andReturn().getResponse();
			assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();


		}
	}

	@Test
	@DisplayName("네이버 응답의 회원 식별자를 확인하고 일회용 state 재사용을 거절한다")
	void naverUsesNestedProfileIdAndValidatesOneTimeState() throws Exception {
		Flow flow = login("naver");
		mvc.perform(get("/api/auth/google/callback").cookie(flow.browser()).param("state", flow.state()))
				.andExpect(redirectedUrl("/enter?loginError=INVALID_STATE"));
		finish("naver", flow);
		mvc.perform(get("/api/auth/naver/callback").cookie(flow.browser()).param("state", flow.state()))
				.andExpect(redirectedUrl("/enter?loginError=INVALID_STATE"));
	}

	@Test
	@DisplayName("구글 계정으로 가입하고 같은 계정으로 다시 로그인한다")
	void googleSignupAndLogin() throws Exception {
		Flow flow = login("google");
		finish("google", flow);
	}


	@Test
	@DisplayName("인증 오류는 공급자 응답을 노출하지 않고 메뉴로 리다이렉트한다")
	void errorsReturnToMenuWithoutLeakingProviderResponses() throws Exception {
		mvc.perform(post("/api/auth/google/signup").param("nickname", "첫가입"))
				.andExpect(redirectedUrl("/enter?loginError=INVALID_STATE"));
		mvc.perform(get("/api/auth/naver/login").param("nickname", "손님").param("returnTo", "//outside.invalid"))
				.andExpect(redirectedUrl("/enter?loginError=INVALID_RETURN"));
		Flow flow = login("naver");
		when(client.accountId(any(), any(), any(), any())).thenThrow(new ApiException(ErrorCode.UNAUTHENTICATED));
		mvc.perform(get("/api/auth/naver/callback").cookie(flow.browser()).param("state", flow.state())
						.param("code", "test")).andExpect(redirectedUrl("/enter?loginError=UNAUTHENTICATED"));

	}

	@Test
	@DisplayName("인증 대기 수를 제한하고 만료된 state를 거절한다")
	void boundsPendingRequestsAndRejectsExpiredState() throws Exception {
		var flow = login("google");
		mvc.perform(get("/api/auth/naver/login").param("nickname", "회원둘"))
				.andExpect(redirectedUrl("/enter?loginError=LOGIN_CAPACITY"));
		clock.set(clock.instant().plusSeconds(301));
		flows.expirePending();
		mvc.perform(get("/api/auth/google/callback").cookie(flow.browser()).param("state", flow.state()))
				.andExpect(redirectedUrl("/enter?loginError=INVALID_STATE"));
		login("naver");
	}

	@Test
	@DisplayName("제공자와 원본 식별자를 함께 사용해 회원을 구분한다")
	void providerAndOriginalIdTogetherIdentifyMember() {
		String key = "A".repeat(255);
		var first = members.findOrCreate(LoginProvider.GOOGLE, key, "회원이름");
		var second = members.findOrCreate(LoginProvider.NAVER, key, "두번째회원");
		assertThat(first.id()).isNotEqualTo(second.id());
		assertThat(members.findOrCreate(LoginProvider.GOOGLE, key, "변경이름")).isEqualTo(first);
		assertThat(members.findOrCreate(LoginProvider.NAVER, "A-_1", "회원셋")).isNotEqualTo(second);
	}

	@Test
	@DisplayName("로그아웃한 세션만 종료하고 다른 로그인은 유지한다")
	void logoutEndsOnlyTheCurrentLogin() {
		var member = members.findOrCreate(LoginProvider.NAVER, "750076", "회원둘");
		var browser = jwt.authenticate(jwt.issue(member)).orElseThrow();
		var other = jwt.issue(member);
		var count = new AtomicInteger();
		assertThat(jwt.attach(browser, "first", count::incrementAndGet)).isTrue();
		assertThat(jwt.attach(browser, "second", count::incrementAndGet)).isTrue();
		jwt.logout(browser);
		assertThat(count.get()).isEqualTo(2);
		assertThat(jwt.renew(browser)).isEmpty();
		assertThat(jwt.parse(other)).contains(member);
	}

	@Test
	@DisplayName("다른 기기로 로그인하면 기존 기기의 세션이 끊긴다")
	void loginElsewhereRevokesOtherDeviceSession() throws Exception {
		var member = members.findOrCreate(LoginProvider.NAVER, "750077", "회원다섯");
		var device1 = jwt.authenticate(jwt.issue(member)).orElseThrow();
		var count = new AtomicInteger();
		assertThat(jwt.attach(device1, "device1-socket", count::incrementAndGet)).isTrue();
		when(client.accountId(any(), any(), any(), any())).thenReturn("750077");

		var flow = login("naver");
		var response = mvc.perform(get("/api/auth/naver/callback").cookie(flow.browser())
						.param("state", flow.state()).param("code", "test-code"))
				.andExpect(redirectedUrl("/enter")).andReturn().getResponse();

		assertThat(count.get()).isEqualTo(1);
		assertThat(jwt.renew(device1)).isEmpty();
		var newCookie = response.getCookie(AuthCookie.NAME);
		assertThat(jwt.parse(newCookie.getValue())).contains(member);
	}

	@Test
	@DisplayName("다른 회원의 로그인은 내 세션에 영향을 주지 않는다")
	void loginByAnotherMemberDoesNotTouchMySession() throws Exception {
		var me = members.findOrCreate(LoginProvider.NAVER, "750078", "회원넷");
		var myToken = jwt.issue(me);
		// 이미 가입된 계정으로 만들어야 callback()이 바로 complete()(revokeOtherSessions 포함)를 타지,
		// 안 그러면 가입 화면으로만 빠져 이번에 바뀐 경로를 전혀 거치지 않는다(재검토에서 지적됨).
		members.findOrCreate(LoginProvider.GOOGLE, "750079", "회원여섯");
		when(client.accountId(any(), any(), any(), any())).thenReturn("750079");

		var flow = login("google");
		mvc.perform(get("/api/auth/google/callback").cookie(flow.browser())
						.param("state", flow.state()).param("code", "test-code"))
				.andExpect(redirectedUrl("/enter"));

		assertThat(jwt.parse(myToken)).contains(me);
	}


}
