package com.if1997.domain.ranking.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.GameResult;
import com.if1997.contract.result.GameResultView;
import com.if1997.contract.room.RoomCloseListener;
import com.if1997.contract.room.RoomContext;

/** 멀티 결산은 방과 별개로 30분간, 싱글 결산은 방이 닫힐 때까지 제공한다. */
@Component
public class GameResultStore implements GameResultView, RoomCloseListener {

	private static final Duration MULTI_RETENTION = Duration.ofMinutes(30);

	private final Clock clock;
	private final ConcurrentMap<String, String> singleGameIdsByRoom = new ConcurrentHashMap<>();
	private final ConcurrentMap<String, SavedResult> resultsByGameId = new ConcurrentHashMap<>();

	public GameResultStore(Clock clock) {
		this.clock = clock;
	}

	void save(GameResult result) {
		Instant expiresAt = result.mode() == GameMode.MULTI ? clock.instant().plus(MULTI_RETENTION) : null;
		resultsByGameId.put(result.gameId(), new SavedResult(result, expiresAt));
		if (result.mode() == GameMode.SINGLE) {
			singleGameIdsByRoom.put(result.roomId(), result.gameId());
		}
	}

	@Override
	public void onRoomClosed(RoomContext room) {
		String gameId = singleGameIdsByRoom.remove(room.roomId());
		if (gameId != null) {
			resultsByGameId.remove(gameId);
		}
	}

	@Override
	public Optional<GameResult> result(String gameId) {
		SavedResult saved = resultsByGameId.get(gameId);
		if (saved == null) {
			return Optional.empty();
		}
		// 정리 작업이 늦어도 30분이 되는 순간부터 조회를 거절한다. 조회로 기한을 연장하지 않는다.
		if (saved.expiredAt(clock.instant())) {
			resultsByGameId.remove(gameId, saved);
			return Optional.empty();
		}
		return Optional.of(saved.result());
	}

	@Scheduled(fixedDelay = 60_000)
	public void evictExpiredResults() {
		Instant now = clock.instant();
		resultsByGameId.values().removeIf(saved -> saved.expiredAt(now));
	}

	private record SavedResult(GameResult result, Instant expiresAt) {
		boolean expiredAt(Instant now) {
			return expiresAt != null && !now.isBefore(expiresAt);
		}
	}
}
