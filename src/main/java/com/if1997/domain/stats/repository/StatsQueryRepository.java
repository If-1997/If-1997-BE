package com.if1997.domain.stats.repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Outcome;

/**
 * 10b 기록 조회·순위표의 읽기 전용 쿼리. 10a(result 패키지)가 쓴 games·game_players를 읽기만 한다.
 * 집계와 인덱스에 맞춘 쿼리가 필요해서 엔티티를 거치지 않고 SQL을 직접 쓴다.
 * V8 이후 시작해 끝까지 마친 판만 조회한다. 최고 기록의 비교 대상에도 같은 조건을 적용한다.
 */
@Repository
public class StatsQueryRepository {

	private static final String FINISHED_GAMES_OF_MEMBER = """
			FROM game_players gp JOIN current_balance_games g ON g.id = gp.game_id
			JOIN (
			    SELECT CAST(:userId AS BIGINT) AS id
			    UNION ALL
			    SELECT id FROM users WHERE merged_into = :userId
			) ids ON ids.id = gp.user_id
			WHERE gp.mode = :mode
			""";

	private final JdbcClient jdbcClient;

	StatsQueryRepository(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	/** 그 회원의 그 모드 판 수, 1등 횟수(공동 1등 포함), 최고 자산. 한 판도 없으면 최고 자산은 null이다. */
	public Summary summaryOf(long userId, GameMode mode) {
		return jdbcClient.sql("""
				SELECT COUNT(*) AS plays,
				       COALESCE(SUM(CASE WHEN gp.rank = 1 THEN 1 ELSE 0 END), 0) AS wins,
				       MAX(gp.final_asset) AS best_asset, SUM(gp.final_asset) AS assets
				""" + FINISHED_GAMES_OF_MEMBER)
				.param("userId", userId)
				.param("mode", mode.name())
				.query((rs, rowNum) -> new Summary(rs.getLong("plays"), rs.getLong("wins"),
						rs.getObject("best_asset", Long.class), rs.getBigDecimal("assets")))
				.single();
	}

	/** 그 회원의 그 모드 판을 최근에 끝난 것부터 limit개. */
	public List<PlayedGame> gamesOf(long userId, GameMode mode, int limit, long offset) {
		return jdbcClient.sql("""
				SELECT gp.game_id, g.finished_at, gp.final_asset, gp.rank, gp.outcome
				""" + FINISHED_GAMES_OF_MEMBER + """
				ORDER BY g.finished_at DESC, gp.id DESC
				LIMIT :limit OFFSET :offset
				""")
				.param("offset", offset)
				.param("userId", userId)
				.param("mode", mode.name())
				.param("limit", limit)
				.query((rs, rowNum) -> new PlayedGame(rs.getObject("game_id", UUID.class), instantOf(rs, "finished_at"),
						rs.getLong("final_asset"), rs.getInt("rank"), Outcome.valueOf(rs.getString("outcome"))))
				.list();
	}

	/** 원래 회원별 최고 기록을 먼저 고른 뒤, 통합한 계정끼리 한 번 더 비교한다. */
	public List<BestGame> topBestGames(GameMode mode, int limit) {
		// 통합으로 사라질 수 있는 후보는 원래 회원 번호 하나당 최대 한 명이다.
		// 먼저 인덱스 순서로 그만큼만 더 읽고, 작은 후보 집합에만 창 함수를 적용한다.
		long merged = jdbcClient.sql("SELECT COUNT(*) FROM users WHERE merged_into IS NOT NULL")
				.query(Long.class).single();
		return jdbcClient.sql("""
				WITH candidates AS (
				    SELECT gp.user_id, gp.nickname, gp.final_asset, g.finished_at
				    FROM game_players gp JOIN current_balance_games g ON g.id = gp.game_id
				    WHERE gp.mode = :mode AND gp.user_id IS NOT NULL
				      AND NOT EXISTS (
				          SELECT 1 FROM game_players better JOIN current_balance_games bg ON bg.id = better.game_id
				          WHERE better.user_id = gp.user_id AND better.mode = gp.mode
				            AND (better.final_asset > gp.final_asset
				                 OR (better.final_asset = gp.final_asset AND bg.finished_at < g.finished_at)
				                 OR (better.final_asset = gp.final_asset AND bg.finished_at = g.finished_at
				                     AND better.id < gp.id)))
				    ORDER BY gp.final_asset DESC, g.finished_at ASC, gp.user_id ASC
				    LIMIT :candidateLimit
				), ranked AS (
				    SELECT c.*, COALESCE(a.merged_into, c.user_id) AS member_id, ROW_NUMBER() OVER (
				        PARTITION BY COALESCE(a.merged_into, c.user_id) ORDER BY c.final_asset DESC, c.finished_at, c.user_id
				    ) AS position_in_account FROM candidates c LEFT JOIN users a ON a.id = c.user_id
				)
				SELECT COALESCE(u.nickname, r.nickname) AS nickname, r.final_asset, r.finished_at
				FROM ranked r LEFT JOIN users u ON u.id = r.member_id
				WHERE r.position_in_account = 1
				ORDER BY r.final_asset DESC, r.finished_at, r.user_id
				LIMIT :limit
				""")
				.param("mode", mode.name())
				.param("candidateLimit", limit + merged)
				.param("limit", limit)
				.query((rs, rowNum) -> new BestGame(rs.getString("nickname"), rs.getLong("final_asset"),
						instantOf(rs, "finished_at")))
				.list();
	}

	/** 본인 판의 종료 시각을 기준으로 결산한다. 다른 계정이나 미저장 판에는 기준 시각이 없다. */
	public Optional<OffsetDateTime> soloFinish(long userId, UUID gameId) {
		// 인증 직후 계정이 통합된 경우에도 순위 쿼리와 같은 대표 회원 번호를 사용한다.
		return jdbcClient.sql("""
				SELECT g.finished_at
				FROM game_players gp JOIN current_balance_games g ON g.id = gp.game_id
				LEFT JOIN users a ON a.id = gp.user_id
				WHERE gp.mode = 'SINGLE' AND gp.game_id = :gameId
				  AND COALESCE(a.merged_into, gp.user_id) = :userId
				""")
				.param("userId", userId).param("gameId", gameId)
				.query(OffsetDateTime.class).optional();
	}

	/** 회원별 한 판을 먼저 고른다. 순위와 전체 인원을 계산한 뒤에만 공개 범위와 본인 행으로 제한한다. */
	public List<SoloBest> soloBests(OffsetDateTime start, OffsetDateTime end, Long viewer, int limit, UUID exclude) {
		String filter = exclude == null ? "" : " AND gp.game_id <> :exclude ";
		var query = jdbcClient.sql("""
				WITH attempts AS (
				    SELECT gp.game_id, gp.user_id, gp.nickname, gp.final_asset, g.finished_at,
				           COALESCE(a.merged_into, gp.user_id) AS member_id,
				           ROW_NUMBER() OVER personal AS attempt,
				           LEAD(gp.final_asset) OVER personal AS runner_up
				    FROM game_players gp JOIN current_balance_games g ON g.id = gp.game_id
				    LEFT JOIN users a ON a.id = gp.user_id
				    WHERE gp.mode = 'SINGLE' AND gp.user_id IS NOT NULL
				      AND g.finished_at >= :start AND g.finished_at < :end
				""" + filter + """
				    WINDOW personal AS (PARTITION BY COALESCE(a.merged_into, gp.user_id)
				        ORDER BY gp.final_asset DESC, g.finished_at, gp.user_id, gp.id)
				), ranked AS (
				    SELECT attempts.*, COUNT(*) OVER () AS participants,
				           ROW_NUMBER() OVER (ORDER BY final_asset DESC, finished_at, user_id) AS position
				    FROM attempts WHERE attempt = 1
				)
				SELECT r.*, COALESCE(u.nickname, r.nickname) AS display_name
				FROM ranked r LEFT JOIN users u ON u.id = r.member_id
				WHERE r.position <= :limit OR r.member_id = :viewer
				ORDER BY r.position
				""").param("start", start).param("end", end).param("viewer", viewer, java.sql.Types.BIGINT)
				.param("limit", limit);
		if (exclude != null) {
			query.param("exclude", exclude);
		}
		return query.query((rs, n) -> new SoloBest(rs.getLong("member_id"), rs.getObject("game_id", UUID.class),
				rs.getString("display_name"), rs.getLong("final_asset"), instantOf(rs, "finished_at"),
				rs.getLong("position"), rs.getLong("participants"), rs.getObject("runner_up", Long.class))).list();
	}

	public record SoloBest(long memberId, UUID gameId, String nickname, long asset, Instant finishedAt,
			long rank, long participants, Long runnerUp) {
	}

	private static Instant instantOf(ResultSet rs, String column) throws SQLException {
		return rs.getObject(column, OffsetDateTime.class).toInstant();
	}

	public record Summary(long plays, long wins, Long bestAsset, BigDecimal assets) {
	}

	public record PlayedGame(UUID gameId, Instant finishedAt, long finalAsset, int rank, Outcome outcome) {
	}

	public record BestGame(String nickname, long finalAsset, Instant finishedAt) {
	}
}
