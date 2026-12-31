package com.if1997.domain.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.Filter;
import jakarta.servlet.http.Cookie;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.auth.security.AuthCookie;
import com.if1997.domain.auth.security.JwtService;
import com.if1997.domain.auth.security.LoginSession;
import com.if1997.domain.room.service.Room;
import com.if1997.domain.room.service.RoomRegistry;
import com.if1997.domain.room.service.RoomService;

/** 실제 보안 설정과 컨트롤러를 모두 올려서, 쿠키로 사람이 구분되는지 요청 단위로 확인한다. */
@SpringBootTest
@ActiveProfiles("test")
class AuthSecurityTest {

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private FilterChainProxy securityFilterChain;

	@Autowired
	private RoomRegistry roomRegistry;

	@Autowired
	private RoomService roomService;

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
	@DisplayName("손님으로 시작하면 HttpOnly 쿠키와 손님 정보를 반환한다")
	void issuesHttpOnlyCookieAndReturnsGuest() throws Exception {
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
	@DisplayName("닉네임 앞뒤 공백을 제거한다")
	void trimsNickname() throws Exception {
		postGuest("{\"nickname\":\"  동욱  \"}")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.nickname").value("동욱"));
	}

	@Test
	@DisplayName("닉네임이 비어 있거나 2~12자 범위를 벗어나면 400을 반환한다")
	void rejectsInvalidNickname() throws Exception {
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
	@DisplayName("기존 쿠키로 다시 시작하면 쿠키 재발급 없이 같은 손님을 반환한다")
	void reusesGuestWithoutReissuingCookie() throws Exception {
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
	@DisplayName("유효한 쿠키가 있으면 내 정보를 반환한다")
	void returnsProfileWithValidCookie() throws Exception {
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
	@DisplayName("쿠키가 없으면 401 UNAUTHENTICATED를 반환한다")
	void rejectsMissingCookie() throws Exception {
		mockMvc.perform(get("/api/me"))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
	}

	@Test
	@DisplayName("쿠키가 손상됐으면 401 UNAUTHENTICATED를 반환한다")
	void rejectsMalformedCookie() throws Exception {
		mockMvc.perform(get("/api/me").cookie(new Cookie(AuthCookie.NAME, "garbage.token.value")))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
	}

	@Test
	@DisplayName("로그아웃하면 인증 쿠키를 지운다")
	void clearsCookieOnLogout() throws Exception {
		Cookie cookie = guestCookie("동욱");

		MvcResult result = mockMvc.perform(post("/api/auth/logout").cookie(cookie))
				.andExpect(status().isNoContent())
				.andReturn();

		String setCookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
		assertThat(setCookie).startsWith(AuthCookie.NAME + "=;");
		assertThat(setCookie).contains("Max-Age=0", "Path=/");
	}

	@Test
	@DisplayName("로그인 없이 로그아웃하면 401을 반환한다")
	void rejectsAnonymousLogout() throws Exception {
		mockMvc.perform(post("/api/auth/logout"))
				.andExpect(status().isUnauthorized());
	}

	// ---- 요청별 접근 규칙 ----

	@Test
	@DisplayName("공개 API는 로그인 없이 호출해도 401을 반환하지 않는다")
	void allowsAnonymousAccessToPublicEndpoints() throws Exception {
		for (String path : new String[] {"/api/rooms/by-code/ABC234", "/api/companies", "/api/leaderboard"}) {
			int statusCode = mockMvc.perform(get(path)).andReturn().getResponse().getStatus();
			assertThat(statusCode).as(path).isNotEqualTo(401);
		}
	}

	@Test
	@DisplayName("로그인 없이 방을 만들면 401을 반환한다")
	void rejectsAnonymousRoomCreation() throws Exception {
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
	@DisplayName("손님마다 서로 다른 식별자를 부여한다")
	void distinguishesGuests() throws Exception {
		Cookie first = guestCookie("첫째");
		Cookie second = guestCookie("둘째");

		postRoom(first).andExpect(status().isOk());
		postRoom(second).andExpect(status().isOk());
		postRoom(first)
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ALREADY_IN_ROOM"));
	}

	// ---- 내 정보의 지금 들어가 있는 방 (이어서 하기 / 새 게임 시작) ----

	private String createSingleRoom(Cookie cookie) throws Exception {
		return JsonPath.read(postRoom(cookie).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString(), "$.roomId");
	}

	private ResultActions startGame(String roomId, Cookie... cookies) throws Exception {
		return mockMvc.perform(withCookies(post("/api/rooms/{roomId}/start", roomId), cookies));
	}

	private ResultActions abandon(String roomId, Cookie cookie) throws Exception {
		return mockMvc.perform(post("/api/rooms/{roomId}/abandon", roomId).cookie(cookie));
	}

	private ResultActions me(Cookie cookie) throws Exception {
		return mockMvc.perform(get("/api/me").cookie(cookie)).andExpect(status().isOk());
	}

	@Test
	@DisplayName("참여한 방이 없으면 내 정보의 roomId, gameId, mode가 모두 null이다")
	void returnsNullRoomFieldsWithoutRoom() throws Exception {
		me(guestCookie("동욱"))
				.andExpect(jsonPath("$.roomId").value(nullValue()))
				.andExpect(jsonPath("$.gameId").value(nullValue()))
				.andExpect(jsonPath("$.mode").value(nullValue()));
	}

	@Test
	@DisplayName("대기실에서는 내 정보에 roomId와 mode가 있고 gameId는 null이다")
	void includesRoomAndModeInLobby() throws Exception {
		Cookie cookie = guestCookie("동욱");
		String roomId = createSingleRoom(cookie);

		me(cookie)
				.andExpect(jsonPath("$.roomId").value(roomId))
				.andExpect(jsonPath("$.gameId").value(nullValue()))
				.andExpect(jsonPath("$.mode").value("SINGLE"));

		abandon(roomId, cookie).andExpect(status().isNoContent());
	}

	@Test
	@DisplayName("내 정보의 gameId로 혼자 하기를 이어가고 포기 후 새 게임을 시작할 수 있다")
	void resumesSoloGameAndAllowsRestartAfterAbandonment() throws Exception {
		Cookie cookie = guestCookie("동욱");
		String roomId = createSingleRoom(cookie);
		String gameId = JsonPath.read(startGame(roomId, cookie).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString(), "$.gameId");

		// 메인 메뉴로 나갔다 온 클라이언트는 /me만으로 진행 중인 게임을 찾는다.
		me(cookie)
				.andExpect(jsonPath("$.roomId").value(roomId))
				.andExpect(jsonPath("$.gameId").value(gameId))
				.andExpect(jsonPath("$.mode").value("SINGLE"));
		mockMvc.perform(get("/api/games/{gameId}/state", gameId).cookie(cookie))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.loop.turn").value(1));
		postRoom(cookie)
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ALREADY_IN_ROOM"));

		abandon(roomId, cookie).andExpect(status().isNoContent());

		me(cookie)
				.andExpect(jsonPath("$.roomId").value(nullValue()))
				.andExpect(jsonPath("$.gameId").value(nullValue()))
				.andExpect(jsonPath("$.mode").value(nullValue()));
		mockMvc.perform(get("/api/games/{gameId}/state", gameId).cookie(cookie))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("GAME_NOT_FOUND"));
		String newRoomId = createSingleRoom(cookie);
		assertThat(newRoomId).isNotEqualTo(roomId);

		abandon(newRoomId, cookie).andExpect(status().isNoContent());
	}

	@Test
	@DisplayName("게임이 끝나 방 배정이 풀리면 내 정보에 방이 표시되지 않는다")
	void omitsRoomAfterGameEnds() throws Exception {
		Cookie cookie = guestCookie("동욱");
		Room room = roomRegistry.findById(createSingleRoom(cookie)).orElseThrow();
		room.withLock(() -> {
			roomService.markPlaying(room);
			roomService.finishGame(room, () -> {});
			return null;
		});

		me(cookie)
				.andExpect(jsonPath("$.roomId").value(nullValue()))
				.andExpect(jsonPath("$.gameId").value(nullValue()))
				.andExpect(jsonPath("$.mode").value(nullValue()));
	}

	@Test
	@DisplayName("내 정보에는 다른 사람의 방이 표시되지 않는다")
	void excludesOtherPlayersRooms() throws Exception {
		Cookie owner = guestCookie("첫째");
		String roomId = createSingleRoom(owner);

		me(guestCookie("둘째")).andExpect(jsonPath("$.roomId").value(nullValue()));

		abandon(roomId, owner).andExpect(status().isNoContent());
	}

	// ---- 게임 활동이 있으면 쿠키를 다시 구움 ----

	@Test
	@DisplayName("게임 시작이 성공하면 같은 손님의 쿠키를 24시간 갱신한다")
	void renewsGuestCookieOnGameStart() throws Exception {
		Cookie cookie = guestCookie("동욱");
		String myId = JsonPath.read(me(cookie).andReturn().getResponse().getContentAsString(), "$.id");
		String roomId = createSingleRoom(cookie);

		MvcResult started = startGame(roomId, cookie).andExpect(status().isOk()).andReturn();

		String setCookie = started.getResponse().getHeader(HttpHeaders.SET_COOKIE);
		assertThat(setCookie).startsWith(AuthCookie.NAME + "=");
		assertThat(setCookie).contains("HttpOnly", "SameSite=Lax", "Path=/", "Max-Age=86400");
		Cookie renewed = started.getResponse().getCookie(AuthCookie.NAME);
		me(renewed).andExpect(jsonPath("$.id").value(myId)).andExpect(jsonPath("$.roomId").value(roomId));

		abandon(roomId, cookie).andExpect(status().isNoContent());
	}

	@Test
	@DisplayName("실패한 게임 활동과 게임 외 요청은 쿠키를 갱신하지 않는다")
	void skipsRenewalOnFailureOrNonGameRequest() throws Exception {
		Cookie cookie = guestCookie("동욱");
		String roomId = createSingleRoom(cookie);

		// 방 만들기, 내 정보, 포기는 게임 활동이 아니다.
		postRoom(cookie).andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
		me(cookie).andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
		// 실패한 게임 시작
		startGame("no-such-room", cookie)
				.andExpect(status().isNotFound())
				.andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
		// 로그인하지 않은 게임 시작
		startGame(roomId)
				.andExpect(status().isUnauthorized())
				.andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));

		abandon(roomId, cookie)
				.andExpect(status().isNoContent())
				.andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
	}

	@Autowired
	private JwtService tokens;

	@Test
	@DisplayName("배속이 실제로 바뀔 때만 쿠키를 갱신하고 정수 외 입력은 거절한다")
	void speedOnlyRenewsOnRealChangesAndRejectsCoercion() throws Exception {
		Cookie cookie = guestCookie("배속확인");
		String room = createSingleRoom(cookie);
		String id = JsonPath.read(startGame(room, cookie).andReturn().getResponse().getContentAsString(), "$.gameId");
		String url = "/api/games/{gameId}/speed";
		for (String invalid : new String[] { "1.5", "2.9", "\"2\"", "4294967298", "null", "true" }) {
			mockMvc.perform(post(url, id).cookie(cookie).contentType(MediaType.APPLICATION_JSON)
							.content("{\"requestId\":\"x\",\"speed\":" + invalid + "}"))
					.andExpect(status().isBadRequest()).andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
		}
		mockMvc.perform(post(url, id).cookie(cookie).contentType(MediaType.APPLICATION_JSON)
						.content("{\"requestId\":\"x\",\"speed\":2}"))
				.andExpect(status().isNoContent()).andExpect(header().exists(HttpHeaders.SET_COOKIE));
		for (String request : new String[] { "x", "y" }) {
			mockMvc.perform(post(url, id).cookie(cookie).contentType(MediaType.APPLICATION_JSON)
							.content("{\"requestId\":\"" + request + "\",\"speed\":2}"))
					.andExpect(status().isNoContent()).andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
		}
		abandon(room, cookie).andExpect(status().isNoContent());
	}

	@Test
	@DisplayName("로그아웃하면 기존 토큰과 갱신 토큰이 모두 무효화되고 재로그인한 회원은 게임을 이어갈 수 있다")
	void renewedAndOriginalTokensEndTogetherAndMemberCanResume() throws Exception {
		var user = new com.if1997.contract.model.Principal(com.if1997.contract.model.PrincipalType.USER,
				"75009", "이어하기");
		var cookie = new Cookie(AuthCookie.NAME, tokens.issue(user));
		String room = createSingleRoom(cookie);
		var response = startGame(room, cookie).andExpect(status().isOk()).andReturn().getResponse();
		assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).doesNotContain("Max-Age");
		var renewed = response.getCookie(AuthCookie.NAME);
		String id = JsonPath.read(response.getContentAsString(), "$.gameId");
		mockMvc.perform(post("/api/games/{gameId}/speed", id).cookie(renewed)
				.contentType(MediaType.APPLICATION_JSON).content("{\"requestId\":\"x2\",\"speed\":2}"))
				.andExpect(status().isNoContent());
		mockMvc.perform(post("/api/auth/logout").cookie(renewed)).andExpect(status().isNoContent());
		for (Cookie expired : new Cookie[] { cookie, renewed }) {
			mockMvc.perform(get("/api/me").cookie(expired)).andExpect(status().isUnauthorized());
		}
		var fresh = new Cookie(AuthCookie.NAME, tokens.issue(user));
		me(fresh).andExpect(jsonPath("$.gameId").value(id));
		mockMvc.perform(get("/api/games/{gameId}/state", id).cookie(fresh))
				.andExpect(status().isOk()).andExpect(jsonPath("$.loop.speed").value(2));
		abandon(room, fresh).andExpect(status().isNoContent());
	}

	@Test
	@DisplayName("손님은 회원 전용 기록을 조회할 수 없다")
	void statsNeedsMembership() throws Exception {
		mockMvc.perform(get("/api/me/stats?mode=SINGLE")).andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/me/stats?mode=SINGLE").cookie(guestCookie("기록손님")))
				.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("LOGIN_REQUIRED"));
	}

	@Test
	@DisplayName("주문과 준비 요청은 처음 반영할 때만 쿠키를 갱신하고 응답 내용은 그대로 유지한다")
	void renewsCookieOnlyWhenGameStateChanges() throws Exception {
		Cookie cookie = guestCookie("주문검증");
		String roomId = createSingleRoom(cookie);
		String id = JsonPath.read(startGame(roomId, cookie).andReturn().getResponse().getContentAsString(), "$.gameId");
		String base = "/api/games/" + id;
		String buy = """
				{"clientOrderId":"b","companyCode":"NEULBOM","side":"BUY","quantity":1}
				""";
		assertRenewedOnlyOnce(cookie, base + "/orders", buy);
		mockMvc.perform(post(base + "/ready").cookie(cookie).contentType(MediaType.APPLICATION_JSON)
						.content("{\"requestId\":\"same\",\"turn\":1,\"ready\":false}"))
				.andExpect(status().isNoContent()).andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
		assertRenewedOnlyOnce(cookie, base + "/ready", "{\"requestId\":\"r\",\"turn\":1,\"ready\":true}");
		abandon(roomId, cookie).andExpect(status().isNoContent());
	}

	private void assertRenewedOnlyOnce(Cookie cookie, String url, String body) throws Exception {
		var first = mockMvc.perform(post(url).cookie(cookie).contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().is2xxSuccessful()).andExpect(header().exists(HttpHeaders.SET_COOKIE))
				.andReturn().getResponse();
		var replay = mockMvc.perform(post(url).cookie(cookie).contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().is(first.getStatus())).andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
				.andReturn().getResponse();
		assertThat(replay.getContentAsString()).isEqualTo(first.getContentAsString());
	}

	@Test
	@DisplayName("인증 후 다른 탭에서 로그아웃하면 이미 수락한 주문은 체결하고 세션은 복원하지 않는다")
	void logoutAfterAuthenticationDoesNotReviveSession() throws Exception {
		var member = new com.if1997.contract.model.Principal(com.if1997.contract.model.PrincipalType.USER,
				"750082", "로그아웃");
		Cookie cookie = new Cookie(AuthCookie.NAME, tokens.issue(member));
		String roomId = createSingleRoom(cookie);
		String id = JsonPath.read(startGame(roomId, cookie).andReturn().getResponse().getContentAsString(), "$.gameId");
		Filter logout = (request, response, chain) -> {
			var auth = SecurityContextHolder.getContext().getAuthentication();
			tokens.logout((LoginSession) auth.getDetails());
			chain.doFilter(request, response);
		};
		var concurrent = MockMvcBuilders.webAppContextSetup(context).addFilters(securityFilterChain, logout).build();
		concurrent.perform(post("/api/games/{id}/orders", id).cookie(cookie).contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"clientOrderId":"c","companyCode":"NEULBOM","side":"BUY","quantity":1}
								"""))
				.andExpect(status().isOk()).andExpect(jsonPath("$.portfolio.holdings.NEULBOM").value(1))
				.andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
		mockMvc.perform(get("/api/me").cookie(cookie)).andExpect(status().isUnauthorized());
		Cookie fresh = new Cookie(AuthCookie.NAME, tokens.issue(member));
		mockMvc.perform(get("/api/games/{id}/portfolio", id).cookie(fresh))
				.andExpect(status().isOk()).andExpect(jsonPath("$.holdings.NEULBOM").value(1));
		abandon(roomId, fresh).andExpect(status().isNoContent());
	}

	@Test
	@DisplayName("혼자 하기 도중 함께 하기 참가와 퇴장이 기존 게임과 잔고를 유지한다")
	void independentActivities() throws Exception {
		var cookie = guestCookie("두모드");
		String solo = createSingleRoom(cookie);
		String game = JsonPath.read(startGame(solo, cookie).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString(), "$.gameId");
		var player = roomRegistry.findById(solo).orElseThrow().seats().getFirst().principal();
		var host = new Principal(PrincipalType.USER, "70970", "친구방장");
		var lobby = roomService.createRoom(host, GameMode.MULTI, 4);
		roomService.joinByInviteCode(player, lobby.inviteCode());
		me(cookie).andExpect(jsonPath("$.single.roomId").value(solo))
				.andExpect(jsonPath("$.single.gameId").value(game))
				.andExpect(jsonPath("$.multi.roomId").value(lobby.roomId()))
				.andExpect(jsonPath("$.multi.gameId").value(nullValue()))
				.andExpect(jsonPath("$.mode").value("MULTI"));
		roomService.leave(player, lobby.roomId());
		me(cookie).andExpect(jsonPath("$.multi").value(nullValue()))
				.andExpect(jsonPath("$.single.gameId").value(game))
				.andExpect(jsonPath("$.mode").value("SINGLE"));
		mockMvc.perform(get("/api/games/{gameId}/state", game).cookie(cookie))
				.andExpect(status().isOk()).andExpect(jsonPath("$.ledger.cash").value(50000000));
		abandon(solo, cookie).andExpect(status().isNoContent());
		roomService.leave(host, lobby.roomId());
	}
}
