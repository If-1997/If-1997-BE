package com.if1997.stats;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.if1997.auth.AuthCookie;
import com.if1997.auth.JwtService;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;

/**
 * 실제 보안 설정과 DB를 모두 올려서, 누가 무엇을 볼 수 있는지와 요청 값 검사를 요청 단위로 확인한다.
 * 카카오 로그인이 아직 없어서, 회원 요청은 회원 토큰을 직접 만들어 쿠키에 싣는다.
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = SavedGames.ISOLATED_DB)
@Transactional
class StatsApiTest {

	private static final long MEMBER_ID = 7L;
	private static final Instant DAY1 = Instant.parse("2026-12-01T00:00:00Z");
	private static final Instant DAY2 = Instant.parse("2026-12-02T00:00:00Z");

	@Autowired
	private WebApplicationContext context;
	@Autowired
	private FilterChainProxy securityFilterChain;
	@Autowired
	private JwtService jwtService;
	@Autowired
	private JdbcTemplate jdbcTemplate;

	private MockMvc mockMvc;
	private SavedGames saved;

	@BeforeEach
	void setUp() {
		mockMvc = MockMvcBuilders.webAppContextSetup(context)
				.addFilters(securityFilterChain)
				.build();
		saved = new SavedGames(jdbcTemplate);
	}

	private Cookie memberCookie() {
		Principal member = new Principal(PrincipalType.USER, String.valueOf(MEMBER_ID), "회원7");
		return new Cookie(AuthCookie.NAME, jwtService.issue(member));
	}

	private Cookie guestCookie() throws Exception {
		return mockMvc.perform(post("/api/auth/guest")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"nickname\":\"손님1\"}"))
				.andExpect(status().isOk())
				.andReturn()
				.getResponse()
				.getCookie(AuthCookie.NAME);
	}

	private ResultActions getMyStats(String query, Cookie cookie) throws Exception {
		return mockMvc.perform(get("/api/me/stats" + query).cookie(cookie));
	}

	private ResultActions getLeaderboard(String query) throws Exception {
		return mockMvc.perform(get("/api/leaderboard" + query));
	}

	// ---- 내 기록 (F10b-1) ----

	@Test
	void 회원은_내_기록을_받는다() throws Exception {
		saved.finishedBy(MEMBER_ID, "회원7", GameMode.MULTI, 4_000_000L, 2, DAY1);
		UUID latest = saved.finishedBy(MEMBER_ID, "회원7", GameMode.MULTI, 15_000_000L, 1, DAY2);

		getMyStats("?mode=MULTI", memberCookie())
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.plays").value(2))
				.andExpect(jsonPath("$.wins").value(1))
				.andExpect(jsonPath("$.bestAsset").value(15_000_000L))
				.andExpect(jsonPath("$.recent.length()").value(2))
				.andExpect(jsonPath("$.recent[0].gameId").value(latest.toString()))
				.andExpect(jsonPath("$.recent[0].finishedAt").value(DAY2.toEpochMilli()))
				.andExpect(jsonPath("$.recent[0].finalAsset").value(15_000_000L))
				.andExpect(jsonPath("$.recent[0].rank").value(1))
				.andExpect(jsonPath("$.recent[0].outcome").value("SURVIVED"))
				.andExpect(jsonPath("$.recent[1].outcome").value("BARELY"));
	}

	@Test
	void 기록이_없는_회원은_0판과_null_최고_자산과_빈_목록을_받는다() throws Exception {
		getMyStats("?mode=SINGLE", memberCookie())
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.plays").value(0))
				.andExpect(jsonPath("$.wins").value(0))
				.andExpect(jsonPath("$.bestAsset").isEmpty())
				.andExpect(jsonPath("$.recent.length()").value(0));
	}

	@Test
	void 손님은_내_기록을_볼_수_없다() throws Exception {
		getMyStats("?mode=SINGLE", guestCookie())
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("LOGIN_REQUIRED"));
	}

	@Test
	void 손님은_요청_값이_틀려도_LOGIN_REQUIRED를_받는다() throws Exception {
		getMyStats("", guestCookie())
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("LOGIN_REQUIRED"));
	}

	@Test
	void 로그인하지_않으면_내_기록은_401이다() throws Exception {
		mockMvc.perform(get("/api/me/stats?mode=SINGLE"))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
	}

	@Test
	void 내_기록의_mode가_없거나_SINGLE_MULTI가_아니면_400이다() throws Exception {
		for (String query : new String[] {"", "?mode=", "?mode=single", "?mode=DUO"}) {
			getMyStats(query, memberCookie())
					.andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		}
	}

	// ---- 순위표 (F10b-2) ----

	@Test
	void 로그인하지_않아도_순위표를_받는다() throws Exception {
		saved.finishedBy(MEMBER_ID, "회원7", GameMode.SINGLE, 15_000_000L, 1, DAY2);
		saved.finishedBy(8L, "회원8", GameMode.SINGLE, 22_000_000L, 1, DAY1);

		getLeaderboard("?mode=SINGLE")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(2))
				.andExpect(jsonPath("$[0].rank").value(1))
				.andExpect(jsonPath("$[0].nickname").value("회원8"))
				.andExpect(jsonPath("$[0].bestAsset").value(22_000_000L))
				.andExpect(jsonPath("$[0].achievedAt").value(DAY1.toEpochMilli()))
				.andExpect(jsonPath("$[1].rank").value(2))
				.andExpect(jsonPath("$[1].nickname").value("회원7"))
				// 누구의 기록인지 가리키는 식별자는 내보내지 않는다.
				.andExpect(jsonPath("$[0].userId").doesNotExist());
	}

	@Test
	void 기록이_없으면_순위표는_빈_배열이다() throws Exception {
		getLeaderboard("?mode=MULTI")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(0));
	}

	@Test
	void limit이_없으면_50명까지만_주고_limit을_주면_그만큼만_준다() throws Exception {
		for (int i = 1; i <= 51; i++) {
			saved.finishedBy(1000L + i, "회원" + i, GameMode.MULTI, i * 100_000L, 1, DAY1);
		}

		getLeaderboard("?mode=MULTI")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(50))
				.andExpect(jsonPath("$[0].bestAsset").value(5_100_000L))
				.andExpect(jsonPath("$[49].rank").value(50))
				.andExpect(jsonPath("$[49].bestAsset").value(200_000L));
		getLeaderboard("?mode=MULTI&limit=50")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(50));
		getLeaderboard("?mode=MULTI&limit=1")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(1))
				.andExpect(jsonPath("$[0].bestAsset").value(5_100_000L));
	}

	@Test
	void 순위표의_limit이_1에서_50_사이의_숫자가_아니면_400이다() throws Exception {
		for (String limit : new String[] {"0", "51", "-1", "abc", "", "1.5", "99999999999"}) {
			getLeaderboard("?mode=SINGLE&limit=" + limit)
					.andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		}
	}

	@Test
	void 순위표의_mode가_없거나_SINGLE_MULTI가_아니면_400이다() throws Exception {
		for (String query : new String[] {"", "?mode=", "?mode=multi", "?limit=10"}) {
			getLeaderboard(query)
					.andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		}
	}
}
