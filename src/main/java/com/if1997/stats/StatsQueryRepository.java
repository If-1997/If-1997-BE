package com.if1997.stats;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Outcome;

/**
 * 10b 기록 조회·순위표의 읽기 전용 쿼리. 10a(result 패키지)가 쓴 games·game_players를 읽기만 한다.
 * 집계와 인덱스에 맞춘 쿼리가 필요해서 엔티티를 거치지 않고 SQL을 직접 쓴다.
 * 세 쿼리 모두 끝까지 마친 판(status = FINISHED)만 본다.
 */
@Repository
class StatsQueryRepository {

	private static final String FINISHED_GAMES_OF_MEMBER = """
			FROM game_players gp JOIN games g ON g.id = gp.game_id
			WHERE gp.user_id = :userId AND gp.mode = :mode AND g.status = 'FINISHED'
			""";

	private final JdbcClient jdbcClient;

	StatsQueryRepository(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	/** 그 회원의 그 모드 판 수, 1등 횟수(공동 1등 포함), 최고 자산. 한 판도 없으면 최고 자산은 null이다. */
	Summary summaryOf(long userId, GameMode mode) {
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
	List<PlayedGame> gamesOf(long userId, GameMode mode, int limit, long offset) {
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

	/**
	 * 회원마다 최고 자산 한 판만 남겨(같은 금액이면 먼저 끝낸 판) 자산이 큰 순으로 limit명 (PRD 순위표 쿼리).
	 * 같은 금액이면 먼저 달성한 사람이 위다. 금액과 시각까지 같으면 user_id가 작은 쪽을 위에 둬서 부를 때마다 순서가 같게 한다.
	 * 손님 행(user_id가 null)은 빠진다.
	 *
	 * <p>"그 회원에게 이보다 나은 판이 없는 행"만 남기는 NOT EXISTS로 쓴다. 회원별로 묶는 DISTINCT ON은 그 모드의
	 * 회원 행을 전부 읽고 정렬해야 해서 인덱스를 타지 못한다(#76에서 EXPLAIN으로 확인). 이 모양이면
	 * index(mode, final_asset desc)를 자산이 큰 쪽부터 읽다가 limit명이 차면 멈추고, 더 나은 판이 있는지는
	 * index(user_id, mode)로 그 회원의 행만 본다. 읽는 행 수는 limit번째 회원의 최고 자산보다 큰 행의 수라서,
	 * 몇몇 회원이 높은 자산의 판을 많이 쌓을수록 늘어난다.
	 */
	List<BestGame> topBestGames(GameMode mode, int limit) {
		return jdbcClient.sql("""
				SELECT gp.nickname, gp.final_asset, g.finished_at
				FROM game_players gp JOIN games g ON g.id = gp.game_id
				WHERE gp.mode = :mode AND gp.user_id IS NOT NULL AND g.status = 'FINISHED'
				  AND NOT EXISTS (
				      SELECT 1
				      FROM game_players better JOIN games bg ON bg.id = better.game_id
				      WHERE better.user_id = gp.user_id AND better.mode = gp.mode AND bg.status = 'FINISHED'
				        AND (better.final_asset > gp.final_asset
				             OR (better.final_asset = gp.final_asset AND bg.finished_at < g.finished_at)
				             OR (better.final_asset = gp.final_asset AND bg.finished_at = g.finished_at
				                 AND better.id < gp.id)))
				ORDER BY gp.final_asset DESC, g.finished_at ASC, gp.user_id ASC
				LIMIT :limit
				""")
				.param("mode", mode.name())
				.param("limit", limit)
				.query((rs, rowNum) -> new BestGame(rs.getString("nickname"), rs.getLong("final_asset"),
						instantOf(rs, "finished_at")))
				.list();
	}

	private static Instant instantOf(ResultSet rs, String column) throws SQLException {
		return rs.getObject(column, OffsetDateTime.class).toInstant();
	}

	record Summary(long plays, long wins, Long bestAsset, BigDecimal assets) {
	}

	record PlayedGame(UUID gameId, Instant finishedAt, long finalAsset, int rank, Outcome outcome) {
	}

	record BestGame(String nickname, long finalAsset, Instant finishedAt) {
	}
}
