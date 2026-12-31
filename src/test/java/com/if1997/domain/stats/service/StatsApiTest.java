package com.if1997.domain.stats.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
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

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.auth.security.AuthCookie;
import com.if1997.domain.auth.security.JwtService;
import com.if1997.domain.stats.repository.StatsQueryRepository;

/**
 * 실제 보안 설정과 DB를 모두 올려서, 누가 무엇을 볼 수 있는지와 요청 값 검사를 요청 단위로 확인한다.
 * 외부 소셜 로그인 없이 회원 요청을 검증하기 위해 테스트에서 회원 토큰을 만들어 쿠키에 싣는다.
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = SavedGames.ISOLATED_DB)
@Transactional
class StatsApiTest {

	private static final long MEMBER_ID = 7L;
	private static final Instant DAY1 = Instant.now().plusSeconds(86400).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
	private static final Instant DAY2 = DAY1.plusSeconds(86400);

	@Autowired
	private WebApplicationContext context;
	@Autowired
	private FilterChainProxy securityFilterChain;
	@Autowired
	private JwtService jwtService;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private StatsQueryRepository repository;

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
	@DisplayName("회원은 자신의 기록을 조회할 수 있다")
	void returnsMemberStats() throws Exception {
		saved.finishedBy(MEMBER_ID, "회원7", GameMode.MULTI, 4_000_000L, 2, DAY1);
		UUID latest = saved.finishedBy(MEMBER_ID, "회원7", GameMode.MULTI, 15_000_000L, 1, DAY2);

		getMyStats("?mode=MULTI", memberCookie())
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.plays").value(2))
				.andExpect(jsonPath("$.wins").value(1))
				.andExpect(jsonPath("$.bestAsset").value(15_000_000L))
				.andExpect(jsonPath("$.records.length()").value(2))
				.andExpect(jsonPath("$.size").value(5))
				.andExpect(jsonPath("$.records[0].profit").value(-35000000))
				.andExpect(jsonPath("$.records[0].returnRate").value(-70))
				.andExpect(jsonPath("$.averageReturn").value(-81))
				.andExpect(jsonPath("$.winRate").value(50))
				.andExpect(jsonPath("$.records[0].gameId").value(latest.toString()))
				.andExpect(jsonPath("$.records[0].finishedAt").value(DAY2.toEpochMilli()))
				.andExpect(jsonPath("$.records[0].finalAsset").value(15_000_000L))
				.andExpect(jsonPath("$.records[0].rank").value(1))
				.andExpect(jsonPath("$.records[0].outcome").value("BARELY"))
				.andExpect(jsonPath("$.records[1].outcome").value("BANKRUPT"));
	}

	@Test
	@DisplayName("기록이 없는 회원은 0판, null 최고 자산, 빈 목록을 받는다")
	void returnsEmptyStatsForNewMember() throws Exception {
		getMyStats("?mode=SINGLE", memberCookie())
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.plays").value(0))
				.andExpect(jsonPath("$.wins").isEmpty())
				.andExpect(jsonPath("$.bestAsset").isEmpty())
				.andExpect(jsonPath("$.records.length()").value(0));
	}

	@Test
	@DisplayName("손님은 내 기록을 조회할 수 없다")
	void deniesGuestStats() throws Exception {
		getMyStats("?mode=SINGLE", guestCookie())
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("LOGIN_REQUIRED"));
	}

	@Test
	@DisplayName("손님은 요청 값이 잘못돼도 LOGIN_REQUIRED를 받는다")
	void checksMembershipBeforeParameters() throws Exception {
		getMyStats("", guestCookie())
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("LOGIN_REQUIRED"));
	}

	@Test
	@DisplayName("로그인 없이 내 기록을 조회하면 401을 반환한다")
	void rejectsAnonymousStats() throws Exception {
		mockMvc.perform(get("/api/me/stats?mode=SINGLE"))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
	}

	@Test
	@DisplayName("내 기록의 모드나 페이지 조건이 잘못되면 400을 반환한다")
	void rejectsInvalidStatsParameters() throws Exception {
		for (String query : new String[] {"", "?mode=", "?mode=single", "?mode=DUO", "?mode=MULTI&page=-1", "?mode=SINGLE&page=x",
				"?mode=MULTI&size=0", "?mode=SINGLE&size=101", "?mode=SINGLE&size=1.5"}) {
			getMyStats(query, memberCookie())
					.andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		}
	}

	// ---- 순위표 (F10b-2) ----

	@Test
	@DisplayName("로그인하지 않아도 순위표를 조회할 수 있다")
	void allowsPublicLeaderboard() throws Exception {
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
	@DisplayName("기록이 없으면 순위표는 빈 배열이다")
	void returnsEmptyLeaderboardWithoutRecords() throws Exception {
		getLeaderboard("?mode=MULTI")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(0));
	}

	@Test
	@DisplayName("순위표는 기본 50명까지 반환하고 limit이 있으면 요청한 수만큼 반환한다")
	void appliesDefaultAndExplicitLeaderboardLimits() throws Exception {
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
	@DisplayName("순위표의 limit이 1~50 범위의 정수가 아니면 400을 반환한다")
	void rejectsInvalidLeaderboardLimit() throws Exception {
		for (String limit : new String[] {"0", "51", "-1", "abc", "", "1.5", "99999999999"}) {
			getLeaderboard("?mode=SINGLE&limit=" + limit)
					.andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		}
	}

	@Test
	@DisplayName("순위표의 mode가 없거나 SINGLE, MULTI가 아니면 400을 반환한다")
	void rejectsInvalidLeaderboardMode() throws Exception {
		for (String query : new String[] {"", "?mode=", "?mode=multi", "?limit=10"}) {
			getLeaderboard(query)
					.andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		}
	}

	private static final String HALL = "/api/leaderboard?mode=SINGLE&view=hall";
	private static final String RESULT = "/api/leaderboard?mode=SINGLE&view=result&gameId=";

	@Test
	void hallIncludesOnlyTop50AndMyOwnRank() throws Exception {
		for (int i = 1; i <= 50; i++) {
			saved.finishedBy(100L + i, "회원" + i, GameMode.SINGLE, 100_000_000L, 1, DAY1.plusSeconds(51 - i));
		}
		saved.finishedBy(MEMBER_ID, "회원7", GameMode.SINGLE, 45_000_000L, 1, DAY1);
		saved.finishedBy(MEMBER_ID, "회원7", GameMode.SINGLE, 40_000_000L, 1, DAY2);
		saved.finishedBy(MEMBER_ID, "회원7", GameMode.MULTI, 340_000_000L, 1, DAY1);
		saved.guest(saved.finished(GameMode.SINGLE, DAY1), 0, "손님", GameMode.SINGLE, 600_000_000L, 1);
		mockMvc.perform(get(HALL + "&period=ALL").cookie(memberCookie()))
				.andExpect(status().isOk()).andExpect(jsonPath("$.participants").value(51))
				.andExpect(jsonPath("$.entries.length()").value(50))
				.andExpect(jsonPath("$.entries[0].nickname").value("회원50"))
				.andExpect(jsonPath("$.entries[0].userId").doesNotExist())
				.andExpect(jsonPath("$.mine.rank").value(51))
				.andExpect(jsonPath("$.mine.returnRate").value(-10))
				.andExpect(jsonPath("$.topPercent").value(100));
		mockMvc.perform(get(HALL + "&period=ALL")).andExpect(status().isOk())
				.andExpect(jsonPath("$.member").value(false)).andExpect(jsonPath("$.mine").isEmpty());
		mockMvc.perform(get(HALL).cookie(guestCookie())).andExpect(status().isOk())
				.andExpect(jsonPath("$.member").value(false));
	}

	@Test
	void soloResultIsPrivateAndUsesBestAtFinish() throws Exception {
		jdbcTemplate.update("""
				INSERT INTO users (id, nickname, nickname_key, created_at, merged_into) VALUES
				(7, '회원7', '회원7', CURRENT_TIMESTAMP, NULL),
				(8, '이전회원', NULL, CURRENT_TIMESTAMP, 7)
				""");
		Instant at = DAY1.truncatedTo(java.time.temporal.ChronoUnit.HOURS).plusSeconds(100);
		UUID first = saved.finishedBy(8L, "이전회원", GameMode.SINGLE, 10_000_000L, 1, at);
		UUID other = saved.finishedBy(9L, "회원9", GameMode.SINGLE, 15_000_000L, 1, at);
		UUID best = saved.finishedBy(MEMBER_ID, "회원7", GameMode.SINGLE, 75_000_000L, 1, at.plusSeconds(1));
		UUID tie = saved.finishedBy(MEMBER_ID, "회원7", GameMode.SINGLE, 75_000_000L, 1, at.plusSeconds(2));
		// 통합 직전의 인증 정보로 이전 계정의 순위를 요청하면 결과를 노출하지 않는다.
		assertThat(context.getBean(SoloRankingService.class).result(8L, first)).isEmpty();
		mockMvc.perform(get(RESULT + first).cookie(memberCookie())).andExpect(status().isOk())
				.andExpect(jsonPath("$.personalBest").value(false));
		mockMvc.perform(get(RESULT + best).cookie(memberCookie())).andExpect(status().isOk())
				.andExpect(jsonPath("$.personalBest").value(true))
				.andExpect(jsonPath("$.monthlyRise").value(1))
				.andExpect(jsonPath("$.monthly.rank").value(1))
				.andExpect(jsonPath("$.yearly.participants").value(2))
				.andExpect(jsonPath("$.allTime.rank").value(1));
		mockMvc.perform(get(RESULT + tie).cookie(memberCookie()))
				.andExpect(jsonPath("$.personalBest").value(false)).andExpect(jsonPath("$.monthlyRise").value(0));
		mockMvc.perform(get(RESULT + other).cookie(memberCookie())).andExpect(status().isNoContent());
		mockMvc.perform(get(RESULT + best).cookie(guestCookie())).andExpect(status().isForbidden());
		mockMvc.perform(get(RESULT + best)).andExpect(status().isUnauthorized());
	}

	@Test
	void checksHallParametersAndEmptyPeriod() throws Exception {
		mockMvc.perform(get(HALL + "&period=YEAR&month=2001-03"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.participants").value(0))
				.andExpect(jsonPath("$.entries").isEmpty());
		for (String query : new String[] {"&month=2020-13", "&month=9999-12", "&period=WEEK"}) {
			mockMvc.perform(get(HALL + query)).andExpect(status().isBadRequest());
		}
		mockMvc.perform(get(RESULT + "not-a-game").cookie(memberCookie())).andExpect(status().isBadRequest());
	}

	@Test
	void periodsChangeAtKoreanMidnightEvenWhenStartedInPreviousYear() {
		Instant boundary = DAY2.atOffset(ZoneOffset.UTC).withDayOfYear(1).plusYears(1)
				.toLocalDate().atStartOfDay().toInstant(ZoneOffset.ofHours(9));
		var rankings = new SoloRankingService(repository, Clock.fixed(boundary, ZoneOffset.UTC));
		saved.finishedBy(MEMBER_ID, "회원7", GameMode.SINGLE, 90_000_000L, 1, boundary.minusSeconds(1));
		UUID january = saved.finishedBy(MEMBER_ID, "회원7", GameMode.SINGLE, 30_000_000L, 1, boundary);
		assertThat(rankings.hall(MEMBER_ID, "MONTH", null).mine().bestAsset()).isEqualTo(30_000_000L);
		assertThat(rankings.hall(MEMBER_ID, "YEAR", null).mine().bestAsset()).isEqualTo(30_000_000L);
		assertThat(rankings.hall(MEMBER_ID, "ALL", null).mine().bestAsset()).isEqualTo(90_000_000L);
		assertThat(rankings.result(MEMBER_ID, january).orElseThrow().personalBest()).isFalse();
	}
}
