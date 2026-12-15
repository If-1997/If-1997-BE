package com.if1997.auth;

import static com.if1997.auth.LoginProvider.GOOGLE;
import static com.if1997.auth.LoginProvider.NAVER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.if1997.common.error.ApiException;
import com.if1997.common.error.ErrorCode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.room.RoomRegistry;

import jakarta.servlet.http.Cookie;

@SpringBootTest
@ActiveProfiles("test")
class AccountManagementTest {
	@Autowired WebApplicationContext context;
	@Autowired FilterChainProxy security;
	@Autowired SocialMembers members;
	@Autowired JwtService jwt;
	@Autowired LoginFlows flows;
	@Autowired RoomRegistry rooms;
	@Autowired JdbcTemplate jdbc;
	@MockitoBean SocialLoginClient client;

	private MockMvc mvc;

	@BeforeEach
	void setup() {
		mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(security).build();
		when(client.authorize(any(), any(), any())).thenAnswer(call ->
				URI.create("https://example.test/" + call.getArgument(0) + "/" + call.getArgument(1)));
	}

	private Cookie cookie(Principal who) {
		return new Cookie(AuthCookie.NAME, jwt.issue(who));
	}

	@Test
	@DisplayName("회원만 변경하고 방에 있거나 7일이 지나지 않으면 변경을 거절한다")
	void nicknamePolicyAndSessionRefresh() throws Exception {
		var user = members.findOrCreate(GOOGLE, "rename", "푸른별");
		var browser = cookie(user);
		var other = cookie(user);
		String path = "/api/me/nickname";
		String body = "{\"nickname\":\"별빛99\"}";
		mvc.perform(get("/api/auth/nickname").param("nickname", "  푸른별 "))
				.andExpect(status().isOk()).andExpect(jsonPath("$.available").value(false));
		mvc.perform(patch(path).cookie(cookie(new Principal(PrincipalType.GUEST, "guest", "손님")))
				.contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
		rooms.assignMember(user.identityKey(), "room");
		try {
			mvc.perform(patch(path).cookie(browser).contentType(MediaType.APPLICATION_JSON).content(body))
					.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ACCOUNT_IN_ROOM"));
		} finally {
			rooms.releaseMember(user.identityKey(), "room");
		}
		mvc.perform(patch(path).cookie(browser).contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk()).andExpect(jsonPath("$.nickname").value("별빛99"));
		mvc.perform(get("/api/me").cookie(other)).andExpect(jsonPath("$.nickname").value("별빛99"));
		mvc.perform(patch(path).cookie(other).contentType(MediaType.APPLICATION_JSON)
				.content("{\"nickname\":\"또변경\"}")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("NICKNAME_COOLDOWN"));
		assertThat(members.available("푸른별")).isTrue();
		assertThat(members.find(GOOGLE, "rename").orElseThrow().nickname()).isEqualTo("별빛99");
	}

	@Test
	@DisplayName("가입 닉네임이 겹치면 소셜 인증 없이 같은 가입 대기 쿠키로 이름을 다시 입력한다")
	void retryTakenNickname() throws Exception {
		members.findOrCreate(NAVER, "taken", "TestName");
		var pending = flows.signup(new LoginFlows.Options(GOOGLE, false, "/enter"), "retry");
		var browser = new Cookie(LoginFlows.COOKIE, java.net.HttpCookie.parse(pending).getFirst().getValue());
		String path = "/api/auth/google/signup";
		mvc.perform(post(path).cookie(browser).param("nickname", " testname "))
				.andExpect(redirectedUrl("/enter?signup=google&loginError=NICKNAME_TAKEN"));
		assertThat(members.find(GOOGLE, "retry")).isEmpty();
		mvc.perform(post(path).cookie(browser).param("nickname", "다시입력")).andExpect(redirectedUrl("/enter"));
		assertThat(members.find(GOOGLE, "retry")).isPresent();
	}

	@Test
	@DisplayName("동시에 같은 이름으로 가입해도 한 회원만 저장한다")
	void concurrentSignup() throws Exception {
		var barrier = new CyclicBarrier(2);
		try (var pool = Executors.newFixedThreadPool(2)) {
			var results = List.of("RaceName", "racename").stream().map(name -> pool.submit(() -> {
				barrier.await();
				try {
					members.findOrCreate(GOOGLE, name, name);
					return "OK";
				} catch (ApiException e) {
					return e.errorCode().name();
				}
			})).toList();
			assertThat(List.of(results.get(0).get(), results.get(1).get()))
					.containsExactlyInAnyOrder("OK", ErrorCode.NICKNAME_TAKEN.name());
		}
	}

	@Test
	@DisplayName("이름 충돌은 변경 기회를 소모하지 않고 7일이 지난 회원은 다시 변경할 수 있다")
	void renameCollisionAndCooldown() {
		var user = members.findOrCreate(NAVER, "change", "바다장부");
		var other = members.findOrCreate(GOOGLE, "reserved", "별장부");
		long id = Long.parseLong(user.id());
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> members.rename(id, other.nickname()))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NICKNAME_TAKEN));
		assertThat(members.rename(id, "달장부").nickname()).isEqualTo("달장부");
		jdbc.update("UPDATE users SET nickname_changed_at = ? WHERE id = ?", OffsetDateTime.now(ZoneOffset.UTC).minusDays(8), id);
		assertThat(members.rename(id, "새장부").nickname()).isEqualTo("새장부");
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM nickname_history WHERE user_id = ?", Long.class, id))
				.isEqualTo(2L);
	}

	@Test
	@DisplayName("닉네임 조회 한도를 초과하면 429로 응답하고 다른 주소는 계속 조회한다")
	void limitsPublicNicknameChecks() throws Exception {
		for (int i = 0; i < LoginRateLimiter.NICKNAME_BURST; i++) {
			mvc.perform(nicknameRequest("192.0.2.1")).andExpect(status().isOk());
		}
		mvc.perform(nicknameRequest("192.0.2.1")).andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.code").value("NICKNAME_RATE_LIMITED"));
		mvc.perform(nicknameRequest("192.0.2.2")).andExpect(status().isOk());
	}

	private MockHttpServletRequestBuilder nicknameRequest(String address) {
		return get("/api/auth/nickname").param("nickname", "확인회원").with(request -> {
			request.setRemoteAddr(address);
			return request;
		});
	}
}
