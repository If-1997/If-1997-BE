package com.if1997.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.SocketTimeoutException;
import java.net.URI;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import com.if1997.common.error.ApiException;
import com.if1997.game.MutableClock;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import jakarta.servlet.http.Cookie;

@SpringBootTest
@ActiveProfiles("test")
class SocialLoginTest {
	@Autowired SocialMembers members;
	@Autowired JwtService jwt;
	private final MutableClock clock = new MutableClock(Instant.now());
	private SocialLoginClient client;
	private LoginFlows flows;
	private final MockEnvironment env = new MockEnvironment();
	private MockRestServiceServer provider;
	private MockMvc mvc;
	private static final KeyPair KEY = signingKey();

	private static KeyPair signingKey() {
		try {
			var generator = KeyPairGenerator.getInstance("RSA");
			generator.initialize(2048);
			return generator.generateKeyPair();
		} catch (java.security.NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	@BeforeEach
	void setup() {
		for (LoginProvider p : LoginProvider.values()) {
			String prefix = p.name();
			env.setProperty(prefix + "_CLIENT_ID", "app");
			env.setProperty(prefix + "_CLIENT_SECRET", "test-only");
			env.setProperty(prefix + "_REDIRECT_URI", "http://localhost/api/auth/"
					+ prefix.toLowerCase(Locale.ROOT) + "/callback");
		}
		var builder = RestClient.builder();
		provider = MockRestServiceServer.bindTo(builder).build();
		client = new SocialLoginClient(env, clock, builder.build(),
				NimbusJwtDecoder.withPublicKey((RSAPublicKey) KEY.getPublic()).build());
		flows = new LoginFlows(clock, new AuthProperties("", false, Duration.ofDays(1), 10, 10, 1));
		var controller = new SocialLoginController(client, members, jwt, flows, new LoginRateLimiter(clock));
		mvc = MockMvcBuilders.standaloneSetup(controller).build();
	}

	private record Flow(Cookie browser, String state, String nonce) {
	}

	private Flow login(String name) throws Exception {
		var response = mvc.perform(get("/api/auth/" + name + "/login")
						.param("remember", "true")).andExpect(status().isFound()).andReturn().getResponse();
		assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).contains("Max-Age=300", "HttpOnly", "SameSite=Lax");
		var params = UriComponentsBuilder.fromUriString(response.getRedirectedUrl()).build().getQueryParams();
		switch (name) {
			case "naver" -> assertThat(params.getFirst("auth_type")).isEqualTo("reauthenticate");
			case "google" -> assertThat(params.getFirst("prompt")).isEqualTo("select_account");
		}
		return new Flow(response.getCookie(LoginFlows.COOKIE),
				params.getFirst("state"), params.getFirst("nonce"));
	}

	private void exchange(LoginProvider p, String json) {
		provider.expect(requestTo(p.tokenUrl)).andExpect(method(HttpMethod.POST))
				.andRespond(withSuccess(json, MediaType.APPLICATION_JSON));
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
		assertThat(user).isEqualTo(members.findOrCreate(LoginProvider.fromPath(name), "750075", null));
		provider.verify();

		provider.reset();
		var again = login(name);
		if (name.equals("google")) {
			exchange(LoginProvider.GOOGLE, googleResponse(again.nonce(), "app"));
		} else {
			exchange(LoginProvider.NAVER, "{\"access_token\":\"test\"}");
			provider.expect(requestTo("https://openapi.naver.com/v1/nid/me"))
					.andRespond(withSuccess("""
							{"resultcode":"00","response":{"id":"750075"}}
							""", MediaType.APPLICATION_JSON));
		}
		var returning = mvc.perform(get("/api/auth/" + name + "/callback").cookie(again.browser())
						.param("state", again.state()).param("code", "second-code"))
				.andExpect(redirectedUrl("/enter")).andReturn().getResponse();
		assertThat(jwt.parse(returning.getCookie(AuthCookie.NAME).getValue())).contains(user);
		provider.verify();
	}

	@Test
	@DisplayName("구글 공개키 조회 장애는 재시도 가능한 오류로 구분한다")
	void unavailableKeysAreRetryable() {
		var builder = RestClient.builder();
		provider = MockRestServiceServer.bindTo(builder).build();
		var offline = new SocialLoginClient(env, clock, builder.build(), token -> {
			throw new org.springframework.security.oauth2.jwt.JwtException("keys unavailable");
		});
		exchange(LoginProvider.GOOGLE, "{\"id_token\":\"test\"}");
		assertThatThrownBy(() -> offline.accountId(LoginProvider.GOOGLE, "code", "state", "nonce"))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.errorCode())
						.isEqualTo(com.if1997.common.error.ErrorCode.SOCIAL_LOGIN_UNAVAILABLE));
		provider.verify();
	}

	@Test
	@DisplayName("로그인 요청 한도는 주소와 로그인 유형별로 분리되며 시간이 지나면 회복된다")
	void loginQuotaRefillsWithoutBlockingOtherAddressesOrProviders() {
		var limiter = new LoginRateLimiter(clock);
		for (int i = 0; i < LoginRateLimiter.BURST; i++) {
			limiter.guest("one");
		}
		assertThatThrownBy(() -> limiter.guest("one")).isInstanceOfSatisfying(ApiException.class,
				e -> assertThat(e.errorCode()).isEqualTo(com.if1997.common.error.ErrorCode.LOGIN_RATE_LIMITED));
		limiter.social("one");
		limiter.guest("two");
		clock.set(clock.instant().plusSeconds(30));
		limiter.guest("one");
		assertThatThrownBy(() -> limiter.guest("one")).isInstanceOf(ApiException.class);
	}

	@Test
	@DisplayName("토큰 교환 중 로그아웃하면 이전 콜백으로 회원 쿠키와 가입 쿠키를 발급하지 않는다")
	void cancelledCallbackCannotIssueLoginOrSignupCookies() throws Exception {
		members.findOrCreate(LoginProvider.NAVER, "cancel-existing", "기존회원");
		for (String key : new String[] { "cancel-existing", "cancel-new" }) {
			var flow = login("naver");
			provider.expect(requestTo(LoginProvider.NAVER.tokenUrl)).andRespond(request -> {
				flows.cancel(flow.browser().getValue());
				return withSuccess("""
						{"access_token":"test"}
						""", MediaType.APPLICATION_JSON).createResponse(request);
			});
			provider.expect(requestTo("https://openapi.naver.com/v1/nid/me")).andRespond(withSuccess("""
					{"resultcode":"00","response":{"id":"%s"}}
					""".formatted(key), MediaType.APPLICATION_JSON));
			var response = mvc.perform(get("/api/auth/naver/callback").cookie(flow.browser())
							.param("state", flow.state()).param("code", "test-code"))
					.andExpect(redirectedUrl("/enter?loginError=INVALID_STATE")).andReturn().getResponse();
			assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();
			provider.verify();
			provider.reset();
		}
	}

	@Test
	@DisplayName("네이버 응답의 회원 식별자를 확인하고 일회용 state 재사용을 거절한다")
	void naverUsesNestedProfileIdAndValidatesOneTimeState() throws Exception {
		Flow flow = login("naver");
		mvc.perform(get("/api/auth/google/callback").cookie(flow.browser()).param("state", flow.state()))
				.andExpect(redirectedUrl("/enter?loginError=INVALID_STATE"));
		exchange(LoginProvider.NAVER, "{\"access_token\":\"naver-test\",\"refresh_token\":\"unused\"}");
		provider.expect(requestTo("https://openapi.naver.com/v1/nid/me"))
				.andExpect(header("Authorization", "Bearer naver-test"))
				.andRespond(withSuccess("""
						{"resultcode":"00","message":"success","response":{"id":"750075","nickname":"ignored"}}
						""", MediaType.APPLICATION_JSON));
		finish("naver", flow);
		mvc.perform(get("/api/auth/naver/callback").cookie(flow.browser()).param("state", flow.state()))
				.andExpect(redirectedUrl("/enter?loginError=INVALID_STATE"));
	}

	private String signedGoogleToken(String nonce, String audience) throws Exception {
		var claims = new JWTClaimsSet.Builder().issuer("https://accounts.google.com")
				.subject("750075").audience(audience).claim("nonce", nonce)
				.issueTime(Date.from(clock.instant())).expirationTime(Date.from(clock.instant().plusSeconds(300)))
				.build();
		var token = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
		token.sign(new RSASSASigner((RSAPrivateKey) KEY.getPrivate()));
		return token.serialize();
	}

	private String googleResponse(String nonce, String audience) throws Exception {
		return "{\"id_token\":\"" + signedGoogleToken(nonce, audience) + "\",\"expires_in\":300}";
	}

	@Test
	@DisplayName("구글의 서명된 ID 토큰으로 가입하고 같은 계정으로 다시 로그인한다")
	void googleChecksSignedIdentity() throws Exception {
		Flow flow = login("google");
		exchange(LoginProvider.GOOGLE, googleResponse(flow.nonce(), "app"));
		finish("google", flow);
	}

	@Test
	@DisplayName("구글 ID 토큰의 nonce 또는 대상이 다르면 인증을 거절한다")
	void rejectsWrongNonceAndAudience() throws Exception {
		exchange(LoginProvider.GOOGLE, googleResponse("other", "app"));
		exchange(LoginProvider.GOOGLE, googleResponse("nonce", "other-app"));
		for (int i = 0; i < 2; i++) {
			assertThatThrownBy(() -> client.accountId(LoginProvider.GOOGLE, "test", "state", "nonce"))
					.isInstanceOf(ApiException.class);
		}
		provider.verify();
	}

	@Test
	@DisplayName("인증 오류는 공급자 응답을 노출하지 않고 메뉴로 리다이렉트한다")
	void errorsReturnToMenuWithoutLeakingProviderResponses() throws Exception {
		mvc.perform(post("/api/auth/google/signup").param("nickname", "첫가입"))
				.andExpect(redirectedUrl("/enter?loginError=INVALID_STATE"));
		mvc.perform(get("/api/auth/naver/login").param("nickname", "손님").param("returnTo", "//outside.invalid"))
				.andExpect(redirectedUrl("/enter?loginError=INVALID_RETURN"));
		Flow flow = login("naver");
		exchange(LoginProvider.NAVER, "{\"error\":\"invalid_grant\",\"error_description\":\"do not forward\"}");
		mvc.perform(get("/api/auth/naver/callback").cookie(flow.browser()).param("state", flow.state())
						.param("code", "test")).andExpect(redirectedUrl("/enter?loginError=UNAUTHENTICATED"));
		provider.verify();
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
	@DisplayName("콜백과 가입 대기는 서로 대신 사용할 수 없으며 각 단계에서 한 번만 꺼낸다")
	void claimsOnlyTheExpectedLoginStepOnce() {
		var options = new LoginFlows.Options(LoginProvider.GOOGLE, false, "/enter");
		String callback = java.net.HttpCookie.parse(flows.begin(options, null, "nonce", "state")).getFirst().getValue();
		assertThat(flows.claimSignup(callback, LoginProvider.GOOGLE)).isNull();
		assertThat(flows.claimCallback(callback, LoginProvider.GOOGLE, null)).isNull();
		assertThat(flows.claimCallback(callback, LoginProvider.GOOGLE, "state")).isNotNull();
		assertThat(flows.claimCallback(callback, LoginProvider.GOOGLE, "state")).isNull();
		assertThat(flows.finish(callback)).isTrue();

		String signup = java.net.HttpCookie.parse(flows.signup(options, "account")).getFirst().getValue();
		assertThat(flows.claimCallback(signup, LoginProvider.GOOGLE, "state")).isNull();
		assertThat(flows.claimSignup(signup, LoginProvider.NAVER)).isNull();
		assertThat(flows.claimSignup(signup, LoginProvider.GOOGLE)).isNotNull();
		assertThat(flows.claimSignup(signup, LoginProvider.GOOGLE)).isNull();
	}

	@Test
	@DisplayName("인증 쿠키와 대기 쿠키의 보안 속성은 같고 경로와 수명은 구분한다")
	void sharesCookieProtectionButKeepsIndependentScope() {
		var secureFlows = new LoginFlows(clock, new AuthProperties("", true, Duration.ofDays(1), 10, 10, 1));
		var options = new LoginFlows.Options(LoginProvider.GOOGLE, false, "/enter");
		String pending = secureFlows.begin(options, null, "nonce", "state");
		String session = AuthCookie.session("test", true).toString();
		for (String cookie : java.util.List.of(pending, session, secureFlows.clearCookie(), AuthCookie.expire(true).toString())) {
			assertThat(cookie).contains("HttpOnly", "Secure", "SameSite=Lax");
		}
		assertThat(pending).contains("Path=/api/auth;", "Max-Age=300;");
		assertThat(session).contains("Path=/;").doesNotContain("Max-Age=");
		assertThat(secureFlows.clearCookie()).contains("Path=/api/auth;", "Max-Age=0;");
	}

	@Test
	@DisplayName("구글 공개키 요청에 연결 3초와 읽기 5초 제한을 적용하고 시간 초과 시 인증하지 않는다")
	void configuresTimeoutsOnGoogleKeyLookup() throws Exception {
		var transport = mock(SimpleClientHttpRequestFactory.class);
		var endpoint = URI.create("https://www.googleapis.com/oauth2/v3/certs");
		when(transport.createRequest(endpoint, HttpMethod.GET)).thenThrow(new SocketTimeoutException());
		var decoder = SocialLoginClient.googleDecoder(transport);
		String token = signedGoogleToken("nonce", "app");

		assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class)
				.hasRootCauseInstanceOf(SocketTimeoutException.class);
		verify(transport).setConnectTimeout(Duration.ofSeconds(3));
		verify(transport).setReadTimeout(Duration.ofSeconds(5));
		verify(transport).createRequest(endpoint, HttpMethod.GET);
	}

	@Test
	@DisplayName("닉네임 확인은 로그인과 별도 한도를 쓰고 1초에 한 건만 회복한다")
	void restoresOneNicknameCheckPerSecond() {
		var limiter = new LoginRateLimiter(clock);
		for (int i = 0; i < LoginRateLimiter.NICKNAME_BURST; i++) limiter.nickname("one");
		limiter.guest("one");
		limiter.social("one");
		clock.set(clock.instant().plusMillis(999));
		assertThatThrownBy(() -> limiter.nickname("one")).isInstanceOf(ApiException.class);
		clock.set(clock.instant().plusMillis(1));
		limiter.nickname("one");
		assertThatThrownBy(() -> limiter.nickname("one")).isInstanceOf(ApiException.class);
	}
}
