package com.if1997.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.test.context.ActiveProfiles;

/** 실제 보안 설정과 컨트롤러를 모두 올려서, 쿠키로 사람이 구분되는지 요청 단위로 확인한다. */
@SpringBootTest
@ActiveProfiles("test")
class AuthSecurityTest {

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private FilterChainProxy securityFilterChain;

	private MockMvc mockMvc;

	@BeforeEach
	void setUp() {
		mockMvc = MockMvcBuilders.webAppContextSetup(context)
				.addFilters(securityFilterChain)
				.build();
	}

	/** MockMvc는 쿠키가 하나도 없는 상태로 cookie()를 부르면 예외를 던지므로, 있을 때만 붙인다. */
	private static MockHttpServletRequestBuilder withCookies(MockHttpServletRequestBuilder request, Cookie... cookies) {
		return cookies.length == 0 ? request : request.cookie(cookies);
	}

	private ResultActions postGuest(String body, Cookie... cookies) throws Exception {
		MockHttpServletRequestBuilder request = post("/api/auth/guest")
				.contentType(MediaType.APPLICATION_JSON)
				.content(body);
		return mockMvc.perform(withCookies(request, cookies));
	}

	private Cookie guestCookie(String nickname) throws Exception {
		MvcResult result = postGuest("{\"nickname\":\"" + nickname + "\"}")
				.andExpect(status().isOk())
				.andReturn();
		return result.getResponse().getCookie(AuthCookie.NAME);
	}

	private ResultActions postRoom(Cookie... cookies) throws Exception {
		MockHttpServletRequestBuilder request = post("/api/rooms")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mode\":\"SINGLE\"}");
		return mockMvc.perform(withCookies(request, cookies));
	}

	// ---- 손님으로 시작 ----

	@Test
	void 손님으로_시작하면_HttpOnly_쿠키가_발급되고_손님_정보가_돌아온다() throws Exception {
		MvcResult result = postGuest("{\"nickname\":\"동욱\"}")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.type").value("GUEST"))
				.andExpect(jsonPath("$.nickname").value("동욱"))
				.andExpect(jsonPath("$.id").isNotEmpty())
				.andReturn();

		String setCookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
		assertThat(setCookie).startsWith(AuthCookie.NAME + "=");
		assertThat(setCookie).contains("HttpOnly", "SameSite=Lax", "Path=/", "Max-Age=86400");
	}

	@Test
	void 앞뒤_공백은_빼고_닉네임으로_쓴다() throws Exception {
		postGuest("{\"nickname\":\"  동욱  \"}")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.nickname").value("동욱"));
	}

	@Test
	void 닉네임이_2자_미만이거나_12자_초과이거나_비어_있으면_400() throws Exception {
		String[] invalid = {"\"a\"", "\"열세글자열세글자열세글자열\"", "\"   \"", "\"\"", "null"};
		for (String nickname : invalid) {
			postGuest("{\"nickname\":" + nickname + "}")
					.andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		}
		postGuest("{}")
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
	}

	@Test
	void 이미_로그인한_쿠키로_다시_시작하면_같은_손님을_돌려주고_쿠키는_새로_굽지_않는다() throws Exception {
		Cookie cookie = guestCookie("동욱");
		String firstId = JsonPath.read(
				mockMvc.perform(get("/api/me").cookie(cookie)).andReturn().getResponse().getContentAsString(),
				"$.id");

		postGuest("{\"nickname\":\"다른이름\"}", cookie)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.id").value(firstId))
				.andExpect(jsonPath("$.nickname").value("동욱"))
				.andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
	}

	// ---- 내 정보와 로그아웃 ----

	@Test
	void 쿠키가_있으면_내_정보를_돌려준다() throws Exception {
		Cookie cookie = guestCookie("동욱");

		mockMvc.perform(get("/api/me").cookie(cookie))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.type").value("GUEST"))
				.andExpect(jsonPath("$.nickname").value("동욱"));
	}

	@Test
	@DisplayName("방이 있으면 /me의 roomId에 그 방을 담는다 (로비 새로고침 복구, #67)")
	void meIncludesRoomIdWhenInARoom() throws Exception {
		Cookie cookie = guestCookie("동욱");
		String roomId = JsonPath.read(
				postRoom(cookie).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(),
				"$.roomId");

		mockMvc.perform(get("/api/me").cookie(cookie))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.roomId").value(roomId));
	}

	@Test
	@DisplayName("방이 없으면 /me의 roomId는 null이다")
	void meHasNullRoomIdWhenNotInARoom() throws Exception {
		Cookie cookie = guestCookie("동욱");

		mockMvc.perform(get("/api/me").cookie(cookie))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.roomId").value(nullValue()));
	}

	@Test
	void 쿠키가_없으면_401_UNAUTHENTICATED() throws Exception {
		mockMvc.perform(get("/api/me"))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
	}

	@Test
	void 쿠키가_깨졌으면_401_UNAUTHENTICATED() throws Exception {
		mockMvc.perform(get("/api/me").cookie(new Cookie(AuthCookie.NAME, "garbage.token.value")))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
	}

	@Test
	void 로그아웃하면_쿠키를_지운다() throws Exception {
		Cookie cookie = guestCookie("동욱");

		MvcResult result = mockMvc.perform(post("/api/auth/logout").cookie(cookie))
				.andExpect(status().isNoContent())
				.andReturn();

		String setCookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
		assertThat(setCookie).startsWith(AuthCookie.NAME + "=;");
		assertThat(setCookie).contains("Max-Age=0", "Path=/");
	}

	@Test
	void 로그인하지_않고_로그아웃하면_401() throws Exception {
		mockMvc.perform(post("/api/auth/logout"))
				.andExpect(status().isUnauthorized());
	}

	// ---- 요청별 접근 규칙 ----

	@Test
	void PRD에서_누구나인_요청은_로그인_없이_401이_아니다() throws Exception {
		for (String path : new String[] {"/api/rooms/by-code/ABC234", "/api/companies", "/api/leaderboard"}) {
			int statusCode = mockMvc.perform(get(path)).andReturn().getResponse().getStatus();
			assertThat(statusCode).as(path).isNotEqualTo(401);
		}
	}

	@Test
	void 로그인_없이_방을_만들면_401() throws Exception {
		postRoom()
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
	}

	@Test
	@DisplayName("로그인 없이 GET /rooms/{roomId}를 부르면 401 (로비 새로고침, #67 — by-code 미리보기와 달리 로그인 필요)")
	void roomByIdWithoutLoginIsUnauthorized() throws Exception {
		mockMvc.perform(get("/api/rooms/{roomId}", "some-room-id"))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
	}

	@Test
	void 손님마다_다른_사람으로_구분된다() throws Exception {
		Cookie first = guestCookie("첫째");
		Cookie second = guestCookie("둘째");

		postRoom(first).andExpect(status().isOk());
		postRoom(second).andExpect(status().isOk());
		postRoom(first)
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ALREADY_IN_ROOM"));
	}
}
