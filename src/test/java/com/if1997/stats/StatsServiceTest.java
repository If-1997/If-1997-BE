package com.if1997.stats;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Outcome;
import com.if1997.stats.dto.LeaderboardEntry;
import com.if1997.stats.dto.MyStatsResponse;
import com.if1997.stats.dto.RecentGameEntry;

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
	private static final Instant DAY1 = Instant.parse("2026-12-01T00:00:00Z");
	private static final Instant DAY2 = Instant.parse("2026-12-02T00:00:00Z");
	private static final Instant DAY3 = Instant.parse("2026-12-03T00:00:00Z");

	@Autowired
	private StatsService statsService;
	@Autowired
	private JdbcTemplate jdbcTemplate;

	private SavedGames saved;

	@BeforeEach
	void setUp() {
		saved = new SavedGames(jdbcTemplate);
	}

	// ---- 내 기록 (F10b-1) ----

	@Test
	void 내_기록은_판_수와_1등_횟수와_최고_자산과_최근_판을_최신순으로_준다() {
		UUID first = saved.finishedBy(ME, "회원1", GameMode.MULTI, 12_000_000L, 1, DAY1);
		UUID second = saved.finishedBy(ME, "회원1", GameMode.MULTI, 2_000_000L, 3, DAY2);
		UUID third = saved.finishedBy(ME, "회원1", GameMode.MULTI, 5_000_000L, 2, DAY3);

		MyStatsResponse stats = statsService.myStats(ME, GameMode.MULTI);

		assertThat(stats.plays()).isEqualTo(3);
		assertThat(stats.wins()).isEqualTo(1);
		assertThat(stats.bestAsset()).isEqualTo(12_000_000L);
		assertThat(stats.recent()).containsExactly(
				new RecentGameEntry(third.toString(), DAY3.toEpochMilli(), 5_000_000L, 2, Outcome.BARELY),
				new RecentGameEntry(second.toString(), DAY2.toEpochMilli(), 2_000_000L, 3, Outcome.BANKRUPT),
				new RecentGameEntry(first.toString(), DAY1.toEpochMilli(), 12_000_000L, 1, Outcome.SURVIVED));
	}

	@Test
	void 공동_1등도_1등_횟수에_센다() {
		UUID gameId = saved.finished(GameMode.MULTI, DAY1);
		saved.member(gameId, 0, ME, "회원1", GameMode.MULTI, 9_000_000L, 1);
		saved.member(gameId, 1, OTHER, "회원2", GameMode.MULTI, 9_000_000L, 1);

		assertThat(statsService.myStats(ME, GameMode.MULTI).wins()).isEqualTo(1);
		assertThat(statsService.myStats(OTHER, GameMode.MULTI).wins()).isEqualTo(1);
	}

	@Test
	void 한_판도_없으면_판_수는_0이고_최고_자산은_null이고_최근_판은_비어_있다() {
		MyStatsResponse stats = statsService.myStats(ME, GameMode.SINGLE);

		assertThat(stats.plays()).isZero();
		assertThat(stats.wins()).isZero();
		assertThat(stats.bestAsset()).isNull();
		assertThat(stats.recent()).isEmpty();
	}

	@Test
	void 내_기록은_모드별로_따로_센다() {
		saved.finishedBy(ME, "회원1", GameMode.SINGLE, 30_000_000L, 1, DAY1);
		saved.finishedBy(ME, "회원1", GameMode.MULTI, 4_000_000L, 2, DAY2);

		MyStatsResponse single = statsService.myStats(ME, GameMode.SINGLE);
		MyStatsResponse multi = statsService.myStats(ME, GameMode.MULTI);

		assertThat(single.plays()).isEqualTo(1);
		assertThat(single.bestAsset()).isEqualTo(30_000_000L);
		assertThat(multi.plays()).isEqualTo(1);
		assertThat(multi.wins()).isZero();
		assertThat(multi.bestAsset()).isEqualTo(4_000_000L);
	}

	@Test
	void 내_기록에_다른_회원과_손님의_판은_섞이지_않는다() {
		UUID gameId = saved.finished(GameMode.MULTI, DAY1);
		saved.member(gameId, 0, ME, "회원1", GameMode.MULTI, 4_000_000L, 3);
		saved.member(gameId, 1, OTHER, "회원2", GameMode.MULTI, 20_000_000L, 1);
		saved.guest(gameId, 2, "손님1", GameMode.MULTI, 15_000_000L, 2);

		MyStatsResponse stats = statsService.myStats(ME, GameMode.MULTI);

		assertThat(stats.plays()).isEqualTo(1);
		assertThat(stats.wins()).isZero();
		assertThat(stats.bestAsset()).isEqualTo(4_000_000L);
		assertThat(stats.recent()).singleElement()
				.satisfies(entry -> assertThat(entry.finalAsset()).isEqualTo(4_000_000L));
	}

	@Test
	void 끝까지_마치지_않은_판은_내_기록에_세지_않는다() {
		saved.finishedBy(ME, "회원1", GameMode.MULTI, 4_000_000L, 2, DAY1);
		for (String status : List.of("ABORTED", "PLAYING")) {
			UUID gameId = saved.game(GameMode.MULTI, status, DAY2);
			saved.member(gameId, 0, ME, "회원1", GameMode.MULTI, 90_000_000L, 1);
		}

		MyStatsResponse stats = statsService.myStats(ME, GameMode.MULTI);

		assertThat(stats.plays()).isEqualTo(1);
		assertThat(stats.wins()).isZero();
		assertThat(stats.bestAsset()).isEqualTo(4_000_000L);
		assertThat(stats.recent()).hasSize(1);
	}

	@Test
	void 열_판이면_열_판을_모두_준다() {
		for (int i = 0; i < 10; i++) {
			saved.finishedBy(ME, "회원1", GameMode.SINGLE, 1_000_000L + i, 1, DAY1.plusSeconds(i));
		}

		assertThat(statsService.myStats(ME, GameMode.SINGLE).recent()).hasSize(10);
	}

	@Test
	void 열한_판_이상이어도_최근_판은_가장_최근_열_판만_주고_합계는_전체로_낸다() {
		for (int i = 0; i < 11; i++) {
			// 가장 오래된 판(i = 0)의 자산이 가장 크다 — 최근 목록에서는 빠져도 최고 자산에는 남아야 한다.
			saved.finishedBy(ME, "회원1", GameMode.SINGLE, 50_000_000L - i, 1, DAY1.plusSeconds(i));
		}

		MyStatsResponse stats = statsService.myStats(ME, GameMode.SINGLE);

		assertThat(stats.plays()).isEqualTo(11);
		assertThat(stats.wins()).isEqualTo(11);
		assertThat(stats.bestAsset()).isEqualTo(50_000_000L);
		assertThat(stats.recent()).hasSize(10);
		assertThat(stats.recent().getFirst().finishedAt()).isEqualTo(DAY1.plusSeconds(10).toEpochMilli());
		assertThat(stats.recent().getLast().finishedAt()).isEqualTo(DAY1.plusSeconds(1).toEpochMilli());
	}

	// ---- 순위표 (F10b-2) ----

	@Test
	void 순위표는_회원마다_최고_자산_한_판만_남겨_자산이_큰_순으로_준다() {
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
	void 같은_금액이면_먼저_달성한_사람이_위다() {
		saved.finishedBy(ME, "회원1", GameMode.SINGLE, 20_000_000L, 1, DAY2);
		saved.finishedBy(OTHER, "회원2", GameMode.SINGLE, 20_000_000L, 1, DAY1);

		List<LeaderboardEntry> leaderboard = statsService.leaderboard(GameMode.SINGLE, 50);

		assertThat(leaderboard).containsExactly(
				new LeaderboardEntry(1, "회원2", 20_000_000L, DAY1.toEpochMilli()),
				new LeaderboardEntry(2, "회원1", 20_000_000L, DAY2.toEpochMilli()));
	}

	@Test
	void 한_회원이_같은_최고_자산을_여러_번_냈으면_먼저_낸_판의_시각으로_겨룬다() {
		saved.finishedBy(ME, "회원1", GameMode.SINGLE, 20_000_000L, 1, DAY1);
		saved.finishedBy(ME, "회원1", GameMode.SINGLE, 20_000_000L, 1, DAY3);
		saved.finishedBy(OTHER, "회원2", GameMode.SINGLE, 20_000_000L, 1, DAY2);

		List<LeaderboardEntry> leaderboard = statsService.leaderboard(GameMode.SINGLE, 50);

		assertThat(leaderboard).containsExactly(
				new LeaderboardEntry(1, "회원1", 20_000_000L, DAY1.toEpochMilli()),
				new LeaderboardEntry(2, "회원2", 20_000_000L, DAY2.toEpochMilli()));
	}

	@Test
	void 한_회원의_최고_자산_판이_금액과_시각까지_같아도_순위표에는_한_번만_나온다() {
		saved.finishedBy(ME, "회원1", GameMode.SINGLE, 20_000_000L, 1, DAY1);
		saved.finishedBy(ME, "회원1", GameMode.SINGLE, 20_000_000L, 1, DAY1);

		assertThat(statsService.leaderboard(GameMode.SINGLE, 50))
				.containsExactly(new LeaderboardEntry(1, "회원1", 20_000_000L, DAY1.toEpochMilli()));
	}

	@Test
	void 금액과_시각이_모두_같으면_부를_때마다_같은_순서로_준다() {
		UUID gameId = saved.finished(GameMode.MULTI, DAY1);
		saved.member(gameId, 0, OTHER, "회원2", GameMode.MULTI, 9_000_000L, 1);
		saved.member(gameId, 1, ME, "회원1", GameMode.MULTI, 9_000_000L, 1);

		List<LeaderboardEntry> leaderboard = statsService.leaderboard(GameMode.MULTI, 50);

		assertThat(leaderboard).extracting(LeaderboardEntry::nickname).containsExactly("회원1", "회원2");
		assertThat(leaderboard).extracting(LeaderboardEntry::rank).containsExactly(1, 2);
	}

	@Test
	void 손님은_순위표에_오르지_않는다() {
		UUID gameId = saved.finished(GameMode.MULTI, DAY1);
		saved.guest(gameId, 0, "손님1", GameMode.MULTI, 99_000_000L, 1);
		saved.member(gameId, 1, ME, "회원1", GameMode.MULTI, 5_000_000L, 2);

		List<LeaderboardEntry> leaderboard = statsService.leaderboard(GameMode.MULTI, 50);

		assertThat(leaderboard).containsExactly(new LeaderboardEntry(1, "회원1", 5_000_000L, DAY1.toEpochMilli()));
	}

	@Test
	void 순위표는_모드별로_따로_낸다() {
		saved.finishedBy(ME, "회원1", GameMode.SINGLE, 40_000_000L, 1, DAY1);
		saved.finishedBy(OTHER, "회원2", GameMode.MULTI, 7_000_000L, 1, DAY2);

		assertThat(statsService.leaderboard(GameMode.SINGLE, 50))
				.containsExactly(new LeaderboardEntry(1, "회원1", 40_000_000L, DAY1.toEpochMilli()));
		assertThat(statsService.leaderboard(GameMode.MULTI, 50))
				.containsExactly(new LeaderboardEntry(1, "회원2", 7_000_000L, DAY2.toEpochMilli()));
	}

	@Test
	void 끝까지_마치지_않은_판은_순위표에_오르지_않는다() {
		for (String status : List.of("ABORTED", "PLAYING")) {
			UUID gameId = saved.game(GameMode.MULTI, status, DAY1);
			saved.member(gameId, 0, ME, "회원1", GameMode.MULTI, 90_000_000L, 1);
		}

		assertThat(statsService.leaderboard(GameMode.MULTI, 50)).isEmpty();
	}

	@Test
	void 끝까지_마치지_않은_판의_자산이_더_커도_끝까지_마친_판으로_순위표에_오른다() {
		saved.finishedBy(ME, "회원1", GameMode.MULTI, 5_000_000L, 2, DAY1);
		UUID aborted = saved.game(GameMode.MULTI, "ABORTED", DAY2);
		saved.member(aborted, 0, ME, "회원1", GameMode.MULTI, 90_000_000L, 1);

		assertThat(statsService.leaderboard(GameMode.MULTI, 50))
				.containsExactly(new LeaderboardEntry(1, "회원1", 5_000_000L, DAY1.toEpochMilli()));
	}

	@Test
	void 다른_모드의_자산이_더_커도_그_모드의_최고_자산으로_순위표에_오른다() {
		saved.finishedBy(ME, "회원1", GameMode.SINGLE, 90_000_000L, 1, DAY1);
		saved.finishedBy(ME, "회원1", GameMode.MULTI, 5_000_000L, 2, DAY2);

		assertThat(statsService.leaderboard(GameMode.MULTI, 50))
				.containsExactly(new LeaderboardEntry(1, "회원1", 5_000_000L, DAY2.toEpochMilli()));
	}

	@Test
	void 기록이_하나도_없으면_순위표는_비어_있다() {
		assertThat(statsService.leaderboard(GameMode.SINGLE, 50)).isEmpty();
	}

	@Test
	void 순위표는_limit명까지만_위에서부터_준다() {
		for (int i = 1; i <= 5; i++) {
			saved.finishedBy(100L + i, "회원" + i, GameMode.SINGLE, i * 1_000_000L, 1, DAY1);
		}

		List<LeaderboardEntry> leaderboard = statsService.leaderboard(GameMode.SINGLE, 3);

		assertThat(leaderboard).extracting(LeaderboardEntry::bestAsset)
				.containsExactly(5_000_000L, 4_000_000L, 3_000_000L);
		assertThat(leaderboard).extracting(LeaderboardEntry::rank).containsExactly(1, 2, 3);
	}
}
