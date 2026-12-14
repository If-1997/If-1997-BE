package com.if1997.result;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;

import com.if1997.contract.GameResultView;
import com.if1997.contract.LedgerView;
import com.if1997.contract.MarketView;
import com.if1997.contract.PhaseListener;
import com.if1997.contract.RoomContext;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.GameResult;
import com.if1997.contract.model.Phase;
import com.if1997.contract.model.Trade;
import com.if1997.game.PhaseListenerOrder;

/**
 * 결과 저장 (모듈 10a, F10a-1, F10a-2). 게임 루프(4)가 방 락 안에서 PhaseListener로 부른다. 호출 순서가
 * 6 → 8 → 9 → 10a로 제일 마지막이라({@link PhaseListenerOrder}), 정상 종료라면 9(순위·결과)가 이미
 * 결과를 남겨 둔 뒤라 바로 읽을 수 있고, 시장(6)·장부(8)도 아직 상태를 지우지 않아 seed·거래 내역을
 * 마저 읽을 수 있다. 제일 마지막이라 이 리스너는 끝나면 자기 상태를 비대칭 없이 항상 지운다(6·8과 다른 점).
 *
 * <p>중단(aborted)이면 9가 결과를 안 남기므로 {@link GameResultView}를 못 쓴다. 그 중 혼자 하기 방치
 * 정리(30분)는 PRD가 저장하지 말라고 정해서 아무것도 안 남긴다 — 그 외(MULTI) 중단은 games 행만
 * ABORTED로 남기되, 시장(6)이 이미 상태를 지워 seed/시나리오는 모른다(null).
 */
@Service
@Order(PhaseListenerOrder.RESULT_STORE)
public class ResultPersistenceListener implements PhaseListener {

	private static final Logger log = LoggerFactory.getLogger(ResultPersistenceListener.class);

	private final GameResultView gameResultView;
	private final MarketView marketView;
	private final LedgerView ledgerView;
	private final GameRecordWriter writer;
	private final Clock clock;
	private final ConcurrentMap<String, GameTracker> trackersByRoomId = new ConcurrentHashMap<>();

	public ResultPersistenceListener(GameResultView gameResultView, MarketView marketView, LedgerView ledgerView,
			GameRecordWriter writer, Clock clock) {
		this.gameResultView = gameResultView;
		this.marketView = marketView;
		this.ledgerView = ledgerView;
		this.writer = writer;
		this.clock = clock;
	}

	@Override
	public void onGameStart(RoomContext room, String gameId) {
		trackersByRoomId.put(room.roomId(), new GameTracker(gameId, Instant.now(clock)));
	}

	@Override
	public void onPhaseStart(RoomContext room, int turn, Phase phase) {
		// 결과 저장은 게임이 끝날 때만 한다.
	}

	@Override
	public void onPlaybackTick(RoomContext room, int turn, int week) {
		// 결과 저장은 게임이 끝날 때만 한다.
	}

	@Override
	public void onGameEnd(RoomContext room, boolean aborted) {
		GameTracker tracker = trackersByRoomId.remove(room.roomId());
		if (tracker == null) {
			log.warn("시작하지 않은 게임의 종료 요청: roomId={}, aborted={}", room.roomId(), aborted);
			return;
		}
		Instant finishedAt = Instant.now(clock);
		room.withLock(() -> {
			if (aborted) {
				saveAborted(room, tracker, finishedAt);
			} else {
				saveFinished(room, tracker, finishedAt);
			}
			return null;
		});
	}

	/** 혼자 하기 방치 정리는 저장하지 않는다 (PRD). 그 외 중단은 games만 ABORTED로 남긴다. */
	private void saveAborted(RoomContext room, GameTracker tracker, Instant finishedAt) {
		if (room.mode() == GameMode.SINGLE) {
			return;
		}
		writer.saveAbortedMulti(tracker.gameId(), room.mode(), tracker.startedAt(), finishedAt);
	}

	private void saveFinished(RoomContext room, GameTracker tracker, Instant finishedAt) {
		Optional<GameResult> result = gameResultView.result(tracker.gameId());
		if (result.isEmpty()) {
			log.warn("정상 종료했지만 아직 결과가 없는 게임: roomId={}, gameId={}", room.roomId(), tracker.gameId());
			return;
		}
		long seed = marketView.seed(room.roomId());
		List<Trade> trades = ledgerView.trades(room.roomId());
		writer.saveFinished(result.get(), seed, trades, tracker.startedAt(), finishedAt);
	}

	private record GameTracker(String gameId, Instant startedAt) {
	}
}
