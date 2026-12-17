package com.if1997.domain.member;

import static com.if1997.contract.auth.LoginProvider.GOOGLE;
import static com.if1997.contract.auth.LoginProvider.NAVER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import com.if1997.contract.auth.SocialIdentityClient;
import com.if1997.contract.member.AccountChangePlan;
import com.if1997.contract.member.VerifiedAccountChange;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.auth.config.AuthProperties;
import com.if1997.domain.auth.controller.AccountController;
import com.if1997.domain.auth.dto.request.NicknameChangeRequest;
import com.if1997.domain.auth.dto.response.MemberResponse;
import com.if1997.domain.auth.security.AuthCookie;
import com.if1997.domain.auth.security.JwtService;
import com.if1997.domain.auth.service.AuthService;
import com.if1997.domain.game.service.MutableClock;
import com.if1997.domain.game.service.QueuedResultGame;
import com.if1997.domain.member.service.MemberService;
import com.if1997.domain.room.service.RoomRegistry;
import com.if1997.domain.stats.service.StatsService;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

@SpringBootTest
@ActiveProfiles("test")
class AccountManagementTest {
	@Autowired WebApplicationContext context;
	@Autowired FilterChainProxy security;
	@Autowired MemberService members;
	@Autowired JwtService jwt;
	@Autowired RoomRegistry rooms;
	@Autowired JdbcTemplate jdbc;
	@Autowired StatsService stats;
	@MockitoBean SocialIdentityClient client;
	@MockitoBean(name = "resultSaveExecutor") Executor saveExecutor;

	private MockMvc mvc;
	private final JsonMapper json = new JsonMapper();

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
	@DisplayName("가입과 변경 및 중복 조회는 공백과 분해형 한글 및 영문 대소문자를 같은 키로 처리한다")
	void usesRootLocaleKeyForRegistrationLookupAndRename() {
		var owner = members.findOrCreate(GOOGLE, "case-owner", "\u3000I별\u2002");
		assertThat(members.available("i별")).isFalse();
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> members.findOrCreate(NAVER, "case-other", "i별"))
				.isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.NICKNAME_TAKEN));
		members.rename(Long.parseLong(owner.id()), "İ달");
		assertThat(members.available("I별")).isTrue();
		members.findOrCreate(NAVER, "case-accent", "Ä별");
		assertThat(members.available("ä별")).isFalse();
		assertThat(members.available("i\u0307달")).isFalse();
	}

	@Test
	@DisplayName("완성형과 분해형 한글 모두 정규화한 길이가 2~12자일 때만 허용한다")
	void validatesHangulLengthAfterNormalization() throws Exception {
		for (var form : List.of(Normalizer.Form.NFC, Normalizer.Form.NFD)) {
			for (int length : List.of(1, 2, 12, 13)) {
				String name = Normalizer.normalize("가".repeat(length), form);
				mvc.perform(get("/api/auth/nickname").param("nickname", " " + name + " "))
						.andExpect(length == 2 || length == 12 ? status().isOk() : status().isBadRequest());
			}
		}
	}

	@Test
	@DisplayName("분해형으로 가입하고 변경해도 완성형으로 저장하고 중복을 판별한다")
	void storesNormalizedNicknameOnSignupAndRename() {
		String original = "푸른하늘아래서";
		String renamed = "은하수너머별빛";
		var user = members.findOrCreate(GOOGLE, "normalized-signup", Normalizer.normalize(original, Normalizer.Form.NFD));
		assertThat(members.find(GOOGLE, "normalized-signup").orElseThrow().nickname()).isEqualTo(original);
		assertThat(members.available(original)).isFalse();

		members.rename(Long.parseLong(user.id()), Normalizer.normalize(renamed, Normalizer.Form.NFD));
		assertThat(members.find(GOOGLE, "normalized-signup").orElseThrow().nickname()).isEqualTo(renamed);
		assertThat(members.available(renamed)).isFalse();
		assertThat(members.available(Normalizer.normalize(renamed, Normalizer.Form.NFD))).isFalse();
	}

	@Test
	@DisplayName("닉네임을 실제로 변경할 때만 쿠키를 갱신하고 같은 이름의 재요청은 이력을 남기지 않는다")
	void renewsCookieOnlyForActualRename() throws Exception {
		var user = members.findOrCreate(GOOGLE, "repeat-name", "첫이름");
		var browser = cookie(user);
		String path = "/api/me/nickname";
		String name = "빛나는별";
		String body = "{\"nickname\":\"" + name + "\"}";
		mvc.perform(patch(path).cookie(browser).contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk()).andExpect(header().exists(HttpHeaders.SET_COOKIE));
		long id = Long.parseLong(user.id());
		var changed = members.account(id);
		assertThat(changed.nicknameChangeAllowedAt()).isNotNull();

		for (String same : List.of(name, " " + Normalizer.normalize(name, Normalizer.Form.NFD) + " ")) {
			mvc.perform(patch(path).cookie(browser).contentType(MediaType.APPLICATION_JSON)
							.content("{\"nickname\":\"" + same + "\"}"))
					.andExpect(status().isOk()).andExpect(jsonPath("$.nickname").value(name))
					.andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
		}
		assertThat(members.account(id)).isEqualTo(changed);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM nickname_history WHERE user_id = ?", Long.class, id))
				.isEqualTo(1L);
	}

	@Test
	@DisplayName("이전 규칙으로 가입한 분해형 한 글자를 유지하면 서버 세션은 원래 시각에 만료된다")
	void preservesLegacyNicknameWithoutExtendingSession() {
		var user = members.findOrCreate(GOOGLE, "legacy-nfd", "기존분해형");
		long id = Long.parseLong(user.id());
		String legacy = Normalizer.normalize("가", Normalizer.Form.NFD);
		jdbc.update("UPDATE users SET nickname = ?, nickname_key = ? WHERE id = ?", legacy, "가", id);
		var principal = members.find(GOOGLE, "legacy-nfd").orElseThrow();
		var clock = new MutableClock(Instant.now());
		var service = new JwtService(context.getBean(JwtEncoder.class), context.getBean(JwtDecoder.class),
				context.getBean(AuthProperties.class), clock, context.getBean(MeterRegistry.class));
		var controller = context.getBean(AccountController.class);
		var session = service.authenticate(service.issue(principal)).orElseThrow();
		var auth = UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of());
		auth.setDetails(session);

		clock.set(clock.instant().plus(Duration.ofMinutes(29)));
		var response = controller.rename(auth, new NicknameChangeRequest("가"));
		assertThat(response.getBody()).isEqualTo(MemberResponse.from(members.account(id)));
		assertThat(response.getHeaders().getFirst(HttpHeaders.SET_COOKIE)).isNull();
		assertThat(members.account(id).nickname()).isEqualTo(legacy);
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> members.rename(id, "나"))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.INVALID_REQUEST));
		clock.set(clock.instant().plus(Duration.ofMinutes(1)));
		assertThat(service.active(session)).isFalse();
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
		rooms.assignMember(user.identityKey(), GameMode.MULTI, "room");
		try {
			mvc.perform(patch(path).cookie(browser).contentType(MediaType.APPLICATION_JSON).content(body))
					.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ACCOUNT_IN_ROOM"));
		} finally {
			rooms.releaseMember(user.identityKey(), GameMode.MULTI, "room");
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
		when(client.accountId(eq(GOOGLE), any(), any(), any())).thenReturn("retry");
		var start = mvc.perform(get("/api/auth/google/login")).andExpect(status().isFound())
				.andReturn().getResponse();
		String url = start.getRedirectedUrl();
		var browser = mvc.perform(get("/api/auth/google/callback").cookie(start.getCookie(AuthService.FLOW_COOKIE))
				.param("state", url.substring(url.lastIndexOf('/') + 1)).param("code", "proof"))
				.andExpect(redirectedUrl("/enter?signup=google")).andReturn().getResponse()
				.getCookie(AuthService.FLOW_COOKIE);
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

	private MockHttpServletResponse callback(Cookie browser, Cookie flow, String url, String name) throws Exception {
		String state = url.substring(url.lastIndexOf('/') + 1);
		return mvc.perform(get("/api/auth/" + name + "/callback").cookie(browser, flow)
				.param("state", state).param("code", "proof")).andReturn().getResponse();
	}

	private Cookie authorize(Cookie browser, String action, String key) throws Exception {
		when(client.accountId(eq(GOOGLE), any(), any(), any())).thenReturn(key);
		when(client.accountId(eq(NAVER), any(), any(), any())).thenReturn("naver-" + key);
		var start = mvc.perform(post("/api/auth/naver/" + action).cookie(browser)
				.contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isOk())
				.andReturn().getResponse();
		var url = json.readTree(start.getContentAsByteArray()).get("authorizationUrl").asString();
		var proof = callback(browser, start.getCookie(AuthService.FLOW_COOKIE), url, "google");
		assertThat(proof.getRedirectedUrl()).startsWith("https://example.test/NAVER/");
		var target = callback(browser, proof.getCookie(AuthService.FLOW_COOKIE), proof.getRedirectedUrl(), "naver");
		assertThat(target.getRedirectedUrl()).isEqualTo("/enter?account=confirm");
		return target.getCookie(AuthService.FLOW_COOKIE);
	}

	private String preview(Cookie browser, Cookie pending, String operation) throws Exception {
		var response = mvc.perform(get("/api/auth/account/pending").cookie(browser, pending))
				.andExpect(status().isOk()).andExpect(jsonPath("$.operation").value(operation))
				.andExpect(jsonPath("$.targetKey").doesNotExist()).andReturn().getResponse();
		return json.readTree(response.getContentAsByteArray()).get("confirmation").asString();
	}

	private ResultActions confirm(Cookie browser, Cookie flow, String action,
			String token, int expected) throws Exception {
		return mvc.perform(post("/api/auth/account/confirm").cookie(browser, flow).contentType(MediaType.APPLICATION_JSON)
				.content("{\"operation\":\"" + action + "\",\"confirmation\":\"" + token + "\"}"))
				.andExpect(status().is(expected));
	}

	@Test
	@DisplayName("두 공급자 인증 후 동일 세션에서 한 번만 연결하며 마지막 로그인 수단은 유지한다")
	void linkAndUnlink() throws Exception {
		var user = members.findOrCreate(GOOGLE, "link", "연결회원");
		var browser = cookie(user);
		mvc.perform(post("/api/auth/google/unlink").cookie(browser).contentType(MediaType.APPLICATION_JSON)
				.content("{}")).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LAST_PROVIDER"));
		var flow = authorize(browser, "link", "link");
		String token = preview(browser, flow, "LINK");
		assertThat(members.find(NAVER, "naver-link")).isEmpty();
		confirm(cookie(user), flow, "LINK", token, 403);
		confirm(browser, flow, "LINK", token, 200);
		confirm(browser, flow, "LINK", token, 403);
		assertThat(members.find(NAVER, "naver-link")).contains(user);
		var unlink = authorize(browser, "unlink", "link");
		confirm(browser, unlink, "UNLINK", preview(browser, unlink, "UNLINK"), 200);
		assertThat(members.find(NAVER, "naver-link")).isEmpty();
		assertThat(members.find(GOOGLE, "link")).contains(user);
	}

	@Test
	@DisplayName("인증한 기존 공급자 계정이 로그인한 회원과 다르면 연결을 시작하지 않는다")
	void rejectWrongOriginalAccount() throws Exception {
		var browser = cookie(members.findOrCreate(GOOGLE, "primary", "첫인증"));
		members.findOrCreate(GOOGLE, "stranger", "다른인증");
		when(client.accountId(eq(GOOGLE), any(), any(), any())).thenReturn("stranger");
		var start = mvc.perform(post("/api/auth/naver/link").cookie(browser)
				.contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn().getResponse();
		String url = json.readTree(start.getContentAsByteArray()).get("authorizationUrl").asString();
		var response = callback(browser, start.getCookie(AuthService.FLOW_COOKIE), url, "google");
		assertThat(response.getRedirectedUrl()).isEqualTo("/enter?loginError=ACCOUNT_VERIFICATION_FAILED");
		assertThat(response.getCookie(AuthCookie.NAME)).isNull();
	}

	@Test
	@DisplayName("동일한 판에 참가한 두 회원을 통합해 한 사람의 기록이 두 번 집계되는 것을 막는다")
	void rejectOverlappingHistories() throws Exception {
		var user = members.findOrCreate(GOOGLE, "same-game", "같은방하나");
		var source = members.findOrCreate(NAVER, "naver-same-game", "같은방둘");
		var id = UUID.randomUUID();
		jdbc.update("INSERT INTO games (id, mode, status, started_at, finished_at) VALUES (?, 'MULTI', 'FINISHED', ?, ?)",
				id, OffsetDateTime.now(), OffsetDateTime.now());
		int seat = 0;
		for (var player : List.of(user, source)) {
			jdbc.update("""
					INSERT INTO game_players (game_id, seat, user_id, nickname, mode, final_cash, final_asset,
					    rank, outcome, finished_connected) VALUES (?, ?, ?, ?, 'MULTI', 0, 12000000, 1, 'SURVIVED', true)
					""", id, seat++, Long.parseLong(player.id()), player.nickname());
		}
		var browser = cookie(user);
		var flow = authorize(browser, "link", "same-game");
		confirm(browser, flow, "MERGE", preview(browser, flow, "MERGE"), 409);
		assertThat(members.find(NAVER, "naver-same-game")).contains(source);
	}

	@Test
	@DisplayName("이름 충돌은 변경 기회를 소모하지 않고 7일이 지난 회원은 다시 변경할 수 있다")
	void renameCollisionAndCooldown() {
		var user = members.findOrCreate(NAVER, "change", "바다장부");
		var other = members.findOrCreate(GOOGLE, "reserved", "별장부");
		long id = Long.parseLong(user.id());
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> members.rename(id, other.nickname()))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NICKNAME_TAKEN));
		assertThat(members.rename(id, "달장부").account().nickname()).isEqualTo("달장부");
		jdbc.update("UPDATE users SET nickname_changed_at = ? WHERE id = ?", OffsetDateTime.now(ZoneOffset.UTC).minusDays(8), id);
		assertThat(members.rename(id, "새장부").account().nickname()).isEqualTo("새장부");
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM nickname_history WHERE user_id = ?", Long.class, id))
				.isEqualTo(2L);
	}

	private void recordGame(Principal user, long asset) {
		var id = UUID.randomUUID();
		jdbc.update("INSERT INTO games (id, mode, status, started_at, finished_at) VALUES (?, 'SINGLE', 'FINISHED', ?, ?)",
				id, OffsetDateTime.now(), OffsetDateTime.now());
		jdbc.update("""
				INSERT INTO game_players (game_id, seat, user_id, nickname, mode, final_cash, final_asset,
				    rank, outcome, finished_connected) VALUES (?, 0, ?, ?, 'SINGLE', 0, ?, 1, 'SURVIVED', true)
				""", id, Long.parseLong(user.id()), user.nickname(), asset);
	}

	@Test
	@DisplayName("이미 가입한 양쪽 계정은 통합을 명시적으로 확인해야 기록과 순위가 한 회원으로 합쳐진다")
	void mergeRequiresExplicitConsent() throws Exception {
		var user = members.findOrCreate(GOOGLE, "merge", "대표계정");
		var source = members.findOrCreate(NAVER, "naver-merge", "추가계정");
		var browser = cookie(user);
		var old = cookie(source);
		recordGame(user, 12_000_000L);
		recordGame(source, 18_000_000L);
		var flow = authorize(browser, "link", "merge");
		String token = preview(browser, flow, "MERGE");
		confirm(browser, flow, "LINK", token, 403);
		assertThat(members.find(NAVER, "naver-merge")).contains(source);
		confirm(browser, flow, "MERGE", token, 200);
		assertThat(jwt.parse(old.getValue())).isEmpty();
		assertThat(members.find(NAVER, "naver-merge")).contains(user);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE id = ? AND oauth_provider IS NULL AND oauth_id IS NULL",
				Long.class, Long.parseLong(source.id()))).isEqualTo(1L);
		var summary = stats.myStats(Long.parseLong(user.id()), GameMode.SINGLE, 0, 5);
		assertThat(summary.plays()).isEqualTo(2);
		assertThat(summary.records()).hasSize(2);
		assertThat(stats.leaderboard(GameMode.SINGLE, 50)).filteredOn(row -> row.nickname().equals("대표계정"))
				.singleElement().satisfies(row -> assertThat(row.bestAsset()).isEqualTo(18_000_000L));
		assertThat(jdbc.queryForObject("SELECT nickname FROM game_players WHERE user_id = ?",
				String.class, Long.parseLong(source.id()))).isEqualTo("추가계정");
	}

	@Test
	@DisplayName("회원 통합 뒤 네이버 연결을 해제해도 대표 회원의 두 경기와 통계 및 순위가 유지된다")
	void retainsMergedHistoryAfterUnlink() throws Exception {
		var user = members.findOrCreate(GOOGLE, "keep-history", "기록대표");
		var source = members.findOrCreate(NAVER, "naver-keep-history", "기록통합대상");
		recordGame(user, 11_000_000L);
		recordGame(source, 19_000_000L);
		var browser = cookie(user);
		var merge = authorize(browser, "link", "keep-history");
		confirm(browser, merge, "MERGE", preview(browser, merge, "MERGE"), 200);

		long id = Long.parseLong(user.id());
		var before = stats.myStats(id, GameMode.SINGLE, 0, 5);
		assertThat(before.plays()).isEqualTo(2);
		assertThat(before.records()).extracting(record -> record.finalAsset())
				.containsExactlyInAnyOrder(11_000_000L, 19_000_000L);

		var unlink = authorize(browser, "unlink", "keep-history");
		confirm(browser, unlink, "UNLINK", preview(browser, unlink, "UNLINK"), 200);
		assertThat(members.find(NAVER, "naver-keep-history")).isEmpty();
		assertThat(members.find(GOOGLE, "keep-history")).contains(user);
		assertThat(stats.myStats(id, GameMode.SINGLE, 0, 5)).isEqualTo(before);
		assertThat(stats.leaderboard(GameMode.SINGLE, 50)).filteredOn(row -> row.nickname().equals("기록대표"))
				.singleElement().satisfies(row -> assertThat(row.bestAsset()).isEqualTo(19_000_000L));
	}

	@Test
	@DisplayName("게임 종료 직후 저장이 밀리면 확인을 보류하고 저장 후 같은 요청으로 중복 참가를 검출한다")
	void waitsForResultBeforeCheckingOverlap() throws Exception {
		var queue = new ArrayList<Runnable>();
		doAnswer(call -> {
			queue.add(call.getArgument(0));
			return null;
		}).when(saveExecutor).execute(any());
		var player = members.findOrCreate(GOOGLE, "delayed", "먼저가입");
		var source = members.findOrCreate(NAVER, "naver-delayed", "나중가입");
		var browser = cookie(player);
		QueuedResultGame.runGame(context, player, source);
		assertThat(queue).hasSize(1);
		assertThat(rooms.roomIdOfMember(player.identityKey())).isEmpty();
		assertThat(rooms.roomIdOfMember(source.identityKey())).isEmpty();

		var flow = authorize(browser, "link", "delayed");
		var token = preview(browser, flow, "MERGE");
		confirm(browser, flow, "MERGE", token, 409).andExpect(jsonPath("$.code").value("ACCOUNT_RESULT_PENDING"));
		queue.getFirst().run();
		confirm(browser, flow, "MERGE", token, 409).andExpect(jsonPath("$.code").value("ACCOUNT_OVERLAP"));
		assertThat(members.find(NAVER, "naver-delayed")).contains(source);
		for (var participant : List.of(player, source)) {
			assertThat(stats.myStats(Long.parseLong(participant.id()), GameMode.MULTI, 0, 10).plays()).isEqualTo(1);
		}
	}

	@Test
	@DisplayName("기존 대표 로그인 수단을 해제하면 남겨 둔 키로 교체하고 해제한 키로 다시 가입할 수 있다")
	void replacesLegacyKeyWhenUnlinkingPrimary() {
		var user = members.findOrCreate(GOOGLE, "old-primary", "대표키변경전");
		long id = Long.parseLong(user.id());
		var link = new VerifiedAccountChange(GOOGLE, "old-primary", NAVER, "kept", AccountChangePlan.Operation.LINK);
		members.apply(user, members.prepare(link, null, user), "session", () -> {});
		var unlink = new VerifiedAccountChange(NAVER, "kept", GOOGLE, "old-primary", AccountChangePlan.Operation.UNLINK);
		members.apply(user, members.prepare(unlink, user, user), "session", () -> {});
		assertThat(jdbc.queryForObject("SELECT oauth_provider || '/' || oauth_id FROM users WHERE id = ?",
				String.class, id)).isEqualTo("NAVER/kept");
		assertThat(members.find(NAVER, "kept")).contains(user);
		assertThat(members.findOrCreate(GOOGLE, "old-primary", "신규회원").id()).isNotEqualTo(user.id());
	}

	@Test
	@DisplayName("닉네임 조회 한도를 초과하면 429로 응답하고 다른 주소는 계속 조회한다")
	void limitsPublicNicknameChecks() throws Exception {
		for (int i = 0; i < 20; i++) {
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
