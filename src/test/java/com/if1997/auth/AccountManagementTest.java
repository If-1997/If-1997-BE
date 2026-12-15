package com.if1997.auth;

import static com.if1997.auth.LoginProvider.GOOGLE;
import static com.if1997.auth.LoginProvider.NAVER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;

import java.net.URI;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.if1997.common.error.ApiException;
import com.if1997.common.error.ErrorCode;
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
}
