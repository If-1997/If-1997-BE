package com.if1997.domain.stats.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Outcome;
import com.if1997.domain.stats.dto.response.LeaderboardEntry;
import com.if1997.domain.stats.dto.response.MyStatsResponse;
import com.if1997.domain.stats.dto.response.RecentGameEntry;

/**
 * 실제 스키마(H2 + Flyway)에 행을 넣고 내 기록과 순위표가 맞게 집계되는지 확인한다 (F10b-1, F10b-2).
 * 테스트마다 넣은 행은 트랜잭션 롤백으로 사라진다.
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = SavedGames.ISOLATED_DB)
@Transactional
class StatsServiceTest {

	private static final long ME = 1L;
	private static final long OTHER = 2L;
	private static final Instant DAY1 = Instant.now().plusSeconds(86400).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
	private static final Instant DAY2 = DAY1.plusSeconds(86400);
	private static final Instant DAY3 = DAY2.plusSeconds(86400);

	@Autowired
	private StatsService statsService;
	@Autowired
	private JdbcTemplate jdbcTemplate;

	private SavedGames saved;

	@BeforeEach
	void setUp() {
		saved = new SavedGames(jdbcTemplate);
	}

	@ParameterizedTest
	@EnumSource(value = GameMode.class, names = {"SINGLE", "MULTI"})
	void 패치_전에_시작한_판은_남겨두되_전적과_최고_기록_비교에서_제외한다(GameMode mode) {
		UUID old = saved.finishedBy(ME, "회원1", mode, 90_000_000L, 1, Instant.EPOCH);
		assertThat(statsService.myStats(ME, mode, 0, 5).plays()).isZero();
		assertThat(statsService.leaderboard(mode, 50)).isEmpty();

		// 패치 뒤에 끝났더라도 시작 시점이 패치 전이면 기존 판이다.
		UUID crossing = saved.game(mode, "FINISHED", Instant.EPOCH, DAY2);
		saved.member(crossing, 0, OTHER, "회원2", mode, 80_000_000L, 1);
		UUID current = saved.finishedBy(ME, "회원1", mode, 50_000_000L, 1, DAY1);

		MyStatsResponse stats = statsService.myStats(ME, mode, 0, 5);
		assertThat(stats.plays()).isOne();
		assertThat(stats.bestAsset()).isEqualTo(50_000_000L);
		assertThat(stats.records()).extracting(RecentGameEntry::gameId).containsExactly(current.toString());
		assertThat(statsService.leaderboard(mode, 50))
				.containsExactly(new LeaderboardEntry(1, "회원1", 50_000_000L, DAY1.toEpochMilli()));
		assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM game_players WHERE game_id = ?",
				Long.class, old)).isOne();
	}

	// ---- 내 기록 (F10b-1) ----

	@Test
	@DisplayName("내 기록은 전체 판 수, 1등 횟수, 최고 자산과 최신순 기록을 반환한다")
	void returnsOverallStatsAndNewestGamesFirst() {
		UUID first = saved.finishedBy(ME, "회원1", GameMode.MULTI, 12_000_000L, 1, DAY1);
		UUID second = saved.finishedBy(ME, "회원1", GameMode.MULTI, 2_000_000L, 3, DAY2);
		UUID third = saved.finishedBy(ME, "회원1", GameMode.MULTI, 5_000_000L, 2, DAY3);

		MyStatsResponse stats = statsService.myStats(ME, GameMode.MULTI, 0, 5);

		assertThat(stats.plays()).isEqualTo(3);
		assertThat(stats.wins()).isEqualTo(1);
		assertThat(stats.bestAsset()).isEqualTo(12_000_000L);
		assertThat(stats.records()).containsExactly(
				new RecentGameEntry(third.toString(), DAY3.toEpochMilli(), 5_000_000L, -45_000_000L, new BigDecimal("-90.00"), 2, Outcome.BANKRUPT),
				new RecentGameEntry(second.toString(), DAY2.toEpochMilli(), 2_000_000L, -48_000_000L, new BigDecimal("-96.00"), 3, Outcome.BANKRUPT),
				new RecentGameEntry(first.toString(), DAY1.toEpochMilli(), 12_000_000L, -38_000_000L, new BigDecimal("-76.00"), 1, Outcome.BARELY));
	}

	@Test
	@DisplayName("공동 1등도 1등 횟수에 포함한다")
	void countsSharedFirstPlaceAsWin() {
		UUID gameId = saved.finished(GameMode.MULTI, DAY1);
		saved.member(gameId, 0, ME, "회원1", GameMode.MULTI, 9_000_000L, 1);
		saved.member(gameId, 1, OTHER, "회원2", GameMode.MULTI, 9_000_000L, 1);

		assertThat(statsService.myStats(ME, GameMode.MULTI, 0, 5).wins()).isEqualTo(1);
		assertThat(statsService.myStats(OTHER, GameMode.MULTI, 0, 5).wins()).isEqualTo(1);
	}

	@Test
	@DisplayName("완료한 판이 없으면 판 수는 0, 최고 자산은 null이고 목록은 비어 있다")
	void returnsZeroPlaysAndEmptyRecordsWithoutGames() {
		MyStatsResponse stats = statsService.myStats(ME, GameMode.SINGLE, 0, 5);

		assertThat(stats.plays()).isZero();
		assertThat(stats.wins()).isNull();
		assertThat(stats.averageReturn()).isNull();
		assertThat(stats.bestAsset()).isNull();
		assertThat(stats.records()).isEmpty();
	}

	@Test
	@DisplayName("내 기록을 모드별로 구분한다")
	void separatesStatsByMode() {
		saved.finishedBy(ME, "회원1", GameMode.SINGLE, 30_000_000L, 1, DAY1);
		saved.finishedBy(ME, "회원1", GameMode.MULTI, 4_000_000L, 2, DAY2);

		MyStatsResponse single = statsService.myStats(ME, GameMode.SINGLE, 0, 5);
		MyStatsResponse multi = statsService.myStats(ME, GameMode.MULTI, 0, 5);

		assertThat(single.plays()).isEqualTo(1);
		assertThat(single.bestAsset()).isEqualTo(30_000_000L);
		assertThat(multi.plays()).isEqualTo(1);
		assertThat(multi.wins()).isZero();
		assertThat(multi.bestAsset()).isEqualTo(4_000_000L);
	}

	@Test
	@DisplayName("내 기록에서 다른 회원과 손님의 판을 제외한다")
	void excludesOtherMembersAndGuests() {
		UUID gameId = saved.finished(GameMode.MULTI, DAY1);
		saved.member(gameId, 0, ME, "회원1", GameMode.MULTI, 4_000_000L, 3);
		saved.member(gameId, 1, OTHER, "회원2", GameMode.MULTI, 20_000_000L, 1);
		saved.guest(gameId, 2, "손님1", GameMode.MULTI, 15_000_000L, 2);

		MyStatsResponse stats = statsService.myStats(ME, GameMode.MULTI, 0, 5);

		assertThat(stats.plays()).isEqualTo(1);
		assertThat(stats.wins()).isZero();
		assertThat(stats.bestAsset()).isEqualTo(4_000_000L);
		assertThat(stats.records()).singleElement()
				.satisfies(entry -> assertThat(entry.finalAsset()).isEqualTo(4_000_000L));
	}

	@Test
	@DisplayName("끝까지 마치지 않은 판은 내 기록에 포함하지 않는다")
	void excludesUnfinishedGamesFromStats() {
		saved.finishedBy(ME, "회원1", GameMode.MULTI, 4_000_000L, 2, DAY1);
		for (String status : List.of("ABORTED", "PLAYING")) {
			UUID gameId = saved.game(GameMode.MULTI, status, DAY2);
			saved.member(gameId, 0, ME, "회원1", GameMode.MULTI, 90_000_000L, 1);
		}

		MyStatsResponse stats = statsService.myStats(ME, GameMode.MULTI, 0, 5);

		assertThat(stats.plays()).isEqualTo(1);
		assertThat(stats.wins()).isZero();
		assertThat(stats.bestAsset()).isEqualTo(4_000_000L);
		assertThat(stats.records()).hasSize(1);
	}

	@Test
	@DisplayName("한 페이지에 열 판을 요청할 수 있다")
	void supportsTenGamesPerPage() {
		for (int i = 0; i < 10; i++) {
			saved.finishedBy(ME, "회원1", GameMode.SINGLE, 1_000_000L + i, 1, DAY1.plusSeconds(i));
		}

		assertThat(statsService.myStats(ME, GameMode.SINGLE, 0, 10).records()).hasSize(10);
	}

	@Test
	@DisplayName("열한 판을 페이지별로 모두 조회하고 통계는 전체 판을 기준으로 계산한다")
	void paginatesAllGamesWithOverallTotals() {
		for (int i = 0; i < 11; i++) {
			// 가장 오래된 판(i = 0)의 자산이 가장 크다 — 최근 목록에서는 빠져도 최고 자산에는 남아야 한다.
			saved.finishedBy(ME, "회원1", GameMode.SINGLE, 50_000_000L - i, 1, DAY1.plusSeconds(i));
		}

		MyStatsResponse stats = statsService.myStats(ME, GameMode.SINGLE, 0, 5);

		assertThat(stats.plays()).isEqualTo(11);
		assertThat(stats.wins()).isNull();
		assertThat(stats.bestAsset()).isEqualTo(50_000_000L);
		assertThat(stats.totalPages()).isEqualTo(3);
		assertThat(stats.records()).hasSize(5);
		assertThat(stats.records().getFirst().finishedAt()).isEqualTo(DAY1.plusSeconds(10).toEpochMilli());
		assertThat(statsService.myStats(ME, GameMode.SINGLE, 1, 5).records()).hasSize(5);
		var last = statsService.myStats(ME, GameMode.SINGLE, 2, 5);
		assertThat(last.records()).singleElement().satisfies(entry -> {
			assertThat(entry.finalAsset()).isEqualTo(50_000_000L);
			assertThat(entry.rank()).isNull();
		});
		assertThat(last.averageReturn()).isEqualTo(stats.averageReturn());
		assertThat(statsService.myStats(ME, GameMode.SINGLE, 3, 5).records()).isEmpty();
	}

	@Test
	@DisplayName("평균 수익률은 평균을 구한 뒤에만 반올림한다")
	void roundsOnlyAfterAveraging() {
		saved.finishedBy(ME, "회원1", GameMode.MULTI, 50_002_500L, 1, DAY2);
		saved.finishedBy(ME, "회원1", GameMode.MULTI, 50_000_000L, 2, DAY1);
		var stats = statsService.myStats(ME, GameMode.MULTI, 0, 1);
		assertThat(stats.records().getFirst().returnRate()).isEqualByComparingTo("0.01");
		assertThat(stats.averageReturn()).isEqualByComparingTo("0.00");
		assertThat(stats.winRate()).isEqualByComparingTo("50.00");
	}

	// ---- 순위표 (F10b-2) ----

	@Test
	@DisplayName("회원별 최고 자산 한 판만 남겨 자산이 큰 순서로 순위를 매긴다")
	void ranksMembersByBestAsset() {
		saved.finishedBy(ME, "회원1", GameMode.MULTI, 8_000_000L, 2, DAY1);
		saved.finishedBy(ME, "회원1#2", GameMode.MULTI, 25_000_000L, 1, DAY2);
		saved.finishedBy(ME, "회원1", GameMode.MULTI, 6_000_000L, 3, DAY3);
		saved.finishedBy(OTHER, "회원2", GameMode.MULTI, 30_000_000L, 1, DAY3);

		List<LeaderboardEntry> leaderboard = statsService.leaderboard(GameMode.MULTI, 50);

		// 회원1은 최고 자산을 낸 판(DAY2)의 이름과 시각으로 한 번만 나온다.
		assertThat(leaderboard).containsExactly(
				new LeaderboardEntry(1, "회원2", 30_000_000L, DAY3.toEpochMilli()),
				new LeaderboardEntry(2, "회원1#2", 25_000_000L, DAY2.toEpochMilli()));
	}

	@Test
	@DisplayName("같은 금액이면 먼저 달성한 사람이 위에 오른다")
	void prefersEarlierAchievementOnTie() {
		saved.finishedBy(ME, "회원1", GameMode.SINGLE, 20_000_000L, 1, DAY2);
		saved.finishedBy(OTHER, "회원2", GameMode.SINGLE, 20_000_000L, 1, DAY1);

		List<LeaderboardEntry> leaderboard = statsService.leaderboard(GameMode.SINGLE, 50);

		assertThat(leaderboard).containsExactly(
				new LeaderboardEntry(1, "회원2", 20_000_000L, DAY1.toEpochMilli()),
				new LeaderboardEntry(2, "회원1", 20_000_000L, DAY2.toEpochMilli()));
	}

	@Test
	@DisplayName("같은 회원이 최고 자산을 여러 번 달성하면 가장 이른 시각으로 비교한다")
	void usesEarliestTimeForRepeatedBestAsset() {
		saved.finishedBy(ME, "회원1", GameMode.SINGLE, 20_000_000L, 1, DAY1);
		saved.finishedBy(ME, "회원1", GameMode.SINGLE, 20_000_000L, 1, DAY3);
		saved.finishedBy(OTHER, "회원2", GameMode.SINGLE, 20_000_000L, 1, DAY2);

		List<LeaderboardEntry> leaderboard = statsService.leaderboard(GameMode.SINGLE, 50);

		assertThat(leaderboard).containsExactly(
				new LeaderboardEntry(1, "회원1", 20_000_000L, DAY1.toEpochMilli()),
				new LeaderboardEntry(2, "회원2", 20_000_000L, DAY2.toEpochMilli()));
	}

	@Test
	@DisplayName("같은 회원의 최고 자산과 달성 시각이 모두 같아도 순위표에 한 번만 표시한다")
	void deduplicatesIdenticalBestGames() {
		saved.finishedBy(ME, "회원1", GameMode.SINGLE, 20_000_000L, 1, DAY1);
		saved.finishedBy(ME, "회원1", GameMode.SINGLE, 20_000_000L, 1, DAY1);

		assertThat(statsService.leaderboard(GameMode.SINGLE, 50))
				.containsExactly(new LeaderboardEntry(1, "회원1", 20_000_000L, DAY1.toEpochMilli()));
	}

	@Test
	@DisplayName("금액과 달성 시각이 같아도 조회할 때마다 순서가 같다")
	void breaksExactTiesConsistently() {
		UUID gameId = saved.finished(GameMode.MULTI, DAY1);
		saved.member(gameId, 0, OTHER, "회원2", GameMode.MULTI, 9_000_000L, 1);
		saved.member(gameId, 1, ME, "회원1", GameMode.MULTI, 9_000_000L, 1);

		List<LeaderboardEntry> leaderboard = statsService.leaderboard(GameMode.MULTI, 50);

		assertThat(leaderboard).extracting(LeaderboardEntry::nickname).containsExactly("회원1", "회원2");
		assertThat(leaderboard).extracting(LeaderboardEntry::rank).containsExactly(1, 2);
	}

	@Test
	@DisplayName("통합 전 두 계정이 상위를 차지해도 다음 사람까지 채우고 변경한 이름을 쓴다")
	void fillsLeaderboardAfterCombiningAccounts() {
		jdbcTemplate.update("""
				INSERT INTO users (id, nickname, nickname_key, created_at, merged_into) VALUES
				(501, '현재회원', '현재회원', CURRENT_TIMESTAMP, NULL),
				(502, '이전회원', NULL, CURRENT_TIMESTAMP, 501),
				(503, '다음회원', '다음회원', CURRENT_TIMESTAMP, NULL)
				""");
		saved.finishedBy(501, "옛이름", GameMode.SINGLE, 18_000_000L, 1, DAY1);
		saved.finishedBy(502, "이전회원", GameMode.SINGLE, 20_000_000L, 1, DAY2);
		saved.finishedBy(503, "다음회원", GameMode.SINGLE, 16_000_000L, 1, DAY3);
		assertThat(statsService.leaderboard(GameMode.SINGLE, 2)).containsExactly(
				new LeaderboardEntry(1, "현재회원", 20_000_000L, DAY2.toEpochMilli()),
				new LeaderboardEntry(2, "다음회원", 16_000_000L, DAY3.toEpochMilli()));
	}

	@Test
	@DisplayName("손님은 순위표에 오르지 않는다")
	void excludesGuestsFromLeaderboard() {
		UUID gameId = saved.finished(GameMode.MULTI, DAY1);
		saved.guest(gameId, 0, "손님1", GameMode.MULTI, 99_000_000L, 1);
		saved.member(gameId, 1, ME, "회원1", GameMode.MULTI, 5_000_000L, 2);

		List<LeaderboardEntry> leaderboard = statsService.leaderboard(GameMode.MULTI, 50);

		assertThat(leaderboard).containsExactly(new LeaderboardEntry(1, "회원1", 5_000_000L, DAY1.toEpochMilli()));
	}

	@Test
	@DisplayName("순위표를 모드별로 구분한다")
	void separatesLeaderboardByMode() {
		saved.finishedBy(ME, "회원1", GameMode.SINGLE, 40_000_000L, 1, DAY1);
		saved.finishedBy(OTHER, "회원2", GameMode.MULTI, 7_000_000L, 1, DAY2);

		assertThat(statsService.leaderboard(GameMode.SINGLE, 50))
				.containsExactly(new LeaderboardEntry(1, "회원1", 40_000_000L, DAY1.toEpochMilli()));
		assertThat(statsService.leaderboard(GameMode.MULTI, 50))
				.containsExactly(new LeaderboardEntry(1, "회원2", 7_000_000L, DAY2.toEpochMilli()));
	}

	@Test
	@DisplayName("끝까지 마치지 않은 판은 순위표에 오르지 않는다")
	void excludesUnfinishedGamesFromLeaderboard() {
		for (String status : List.of("ABORTED", "PLAYING")) {
			UUID gameId = saved.game(GameMode.MULTI, status, DAY1);
			saved.member(gameId, 0, ME, "회원1", GameMode.MULTI, 90_000_000L, 1);
		}

		assertThat(statsService.leaderboard(GameMode.MULTI, 50)).isEmpty();
	}

	@Test
	@DisplayName("미완료 판의 자산이 더 커도 완료한 판으로 순위표에 오른다")
	void ignoresHigherAssetsInUnfinishedGames() {
		saved.finishedBy(ME, "회원1", GameMode.MULTI, 5_000_000L, 2, DAY1);
		UUID aborted = saved.game(GameMode.MULTI, "ABORTED", DAY2);
		saved.member(aborted, 0, ME, "회원1", GameMode.MULTI, 90_000_000L, 1);

		assertThat(statsService.leaderboard(GameMode.MULTI, 50))
				.containsExactly(new LeaderboardEntry(1, "회원1", 5_000_000L, DAY1.toEpochMilli()));
	}

	@Test
	@DisplayName("다른 모드의 자산이 더 커도 요청한 모드의 최고 자산으로 순위를 매긴다")
	void usesBestAssetWithinRequestedMode() {
		saved.finishedBy(ME, "회원1", GameMode.SINGLE, 90_000_000L, 1, DAY1);
		saved.finishedBy(ME, "회원1", GameMode.MULTI, 5_000_000L, 2, DAY2);

		assertThat(statsService.leaderboard(GameMode.MULTI, 50))
				.containsExactly(new LeaderboardEntry(1, "회원1", 5_000_000L, DAY2.toEpochMilli()));
	}

	@Test
	@DisplayName("기록이 하나도 없으면 순위표가 비어 있다")
	void returnsEmptyLeaderboardWithoutGames() {
		assertThat(statsService.leaderboard(GameMode.SINGLE, 50)).isEmpty();
	}

	@Test
	@DisplayName("순위표는 상위 limit명까지만 반환한다")
	void limitsLeaderboardFromTop() {
		for (int i = 1; i <= 5; i++) {
			saved.finishedBy(100L + i, "회원" + i, GameMode.SINGLE, i * 1_000_000L, 1, DAY1);
		}

		List<LeaderboardEntry> leaderboard = statsService.leaderboard(GameMode.SINGLE, 3);

		assertThat(leaderboard).extracting(LeaderboardEntry::bestAsset)
				.containsExactly(5_000_000L, 4_000_000L, 3_000_000L);
		assertThat(leaderboard).extracting(LeaderboardEntry::rank).containsExactly(1, 2, 3);
	}
}
