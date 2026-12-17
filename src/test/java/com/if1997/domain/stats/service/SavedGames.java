package com.if1997.domain.stats.service;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;

import com.if1997.contract.model.GameMode;

/**
 * 10a가 저장했을 법한 games·game_players 행을 테스트에서 직접 넣는다.
 * 10b는 읽기만 하므로, 쓰는 쪽(10a) 코드를 거치지 않고 원하는 모양의 행을 바로 만든다.
 */
final class SavedGames {

	/** 다른 테스트 클래스가 남긴 행과 섞이지 않게 10b 테스트만 쓰는 인메모리 DB. */
	static final String ISOLATED_DB =
			"spring.datasource.url=jdbc:h2:mem:if1997-stats;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";

	private final JdbcTemplate jdbcTemplate;

	SavedGames(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	/** 끝까지 마친 판. */
	UUID finished(GameMode mode, Instant finishedAt) {
		return game(mode, "FINISHED", finishedAt);
	}

	UUID game(GameMode mode, String status, Instant finishedAt) {
		return game(mode, status, finishedAt.minusSeconds(3600), finishedAt);
	}

	UUID game(GameMode mode, String status, Instant startedAt, Instant finishedAt) {
		UUID gameId = UUID.randomUUID();
		jdbcTemplate.update(
				"INSERT INTO games (id, mode, status, started_at, finished_at) VALUES (?, ?, ?, ?, ?)",
				gameId, mode.name(), status, startedAt.atOffset(ZoneOffset.UTC),
				finishedAt.atOffset(ZoneOffset.UTC));
		return gameId;
	}

	/** 그 판에 앉은 회원. */
	void member(UUID gameId, int seat, long userId, String nickname, GameMode mode, long finalAsset, int rank) {
		player(gameId, seat, userId, null, nickname, mode, finalAsset, rank);
	}

	/** 그 판에 앉은 손님. */
	void guest(UUID gameId, int seat, String nickname, GameMode mode, long finalAsset, int rank) {
		player(gameId, seat, null, UUID.randomUUID(), nickname, mode, finalAsset, rank);
	}

	/** 회원 혼자 끝낸 판 하나를 만든다. */
	UUID finishedBy(long userId, String nickname, GameMode mode, long finalAsset, int rank, Instant finishedAt) {
		UUID gameId = finished(mode, finishedAt);
		member(gameId, 0, userId, nickname, mode, finalAsset, rank);
		return gameId;
	}

	private void player(UUID gameId, int seat, Long userId, UUID guestId, String nickname, GameMode mode,
			long finalAsset, int rank) {
		jdbcTemplate.update("""
				INSERT INTO game_players (game_id, seat, user_id, guest_id, nickname, mode, final_cash, final_asset,
				    rank, outcome, finished_connected)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
				""", gameId, seat, userId, guestId, nickname, mode.name(), finalAsset, finalAsset, rank,
				outcomeOf(finalAsset), true);
	}

	/** F9-2 기준: 3,000만 원 이상 생존, 1,000만 원 이상 겨우 버팀, 그 아래 파산. */
	private static String outcomeOf(long finalAsset) {
		if (finalAsset >= 30_000_000L) {
			return "SURVIVED";
		}
		return finalAsset >= 10_000_000L ? "BARELY" : "BANKRUPT";
	}
}
