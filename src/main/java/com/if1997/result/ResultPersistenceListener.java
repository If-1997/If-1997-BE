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
 *
 * <p><b>알려진 한계 (이번 이슈 범위 밖, 후속 이슈로 제안)</b>
 * <ul>
 * <li>onGameEnd를 부르는 쪽(GameLoopService)이 6·8·9·10a 전체를 하나의 방 락 안에서 순서대로 부른다
 * ({@code runTimer}/{@code onRoomClosed} 참고) — 그래서 10a가 따로 락을 잡지 않아도 이 메서드가 실행되는
 * 동안 방 락은 이미 잡혀 있다. 6·8·9는 메모리 연산이라 빨랐지만, 10a는 DB 왕복이 끼어들어 그 방의
 * 다른 요청(채팅, 포트폴리오 조회 등)이 DB가 느려지는 동안 함께 막힐 수 있다. 제대로 고치려면
 * 게임 루프가 10a 저장을 락 밖(비동기)으로 빼야 하는데, 그건 모듈 4의 설계 변경이라 이 이슈 범위를
 * 넘는다.
 * <li>게임 루프(4)의 {@code GameLoopService.callListeners}가 리스너 예외를 로그만 남기고 삼키므로, FK
 * 같은 데이터 문제가 아니라 일시적 DB 장애(커넥션 풀 고갈, 타임아웃 등)만으로도 그 판의 기록이 재시도
 * 없이 조용히 영구 소실될 수 있다. 저장 실패를 재시도하거나 별도로 알리는 건 이 이슈 범위 밖이다 —
 * 아래 {@code onGameEnd}는 최소한 어떤 게임이 왜 실패했는지 로그에 남긴다.
 * </ul>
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
		try {
			if (aborted) {
				saveAborted(room, tracker, finishedAt);
			} else {
				saveFinished(room, tracker, finishedAt);
			}
		} catch (RuntimeException e) {
			// 호출하는 쪽(GameLoopService)은 리스너 예외를 로그만 남기고 삼킨다 — 적어도 어떤 게임의
			// 기록이 저장되지 못했는지는 남겨서, 재시도는 못 해도 수동 복구의 단서는 남긴다.
			log.error("게임 결과 저장 실패 — 이 판의 기록은 남지 않는다: roomId={}, gameId={}, aborted={}",
					room.roomId(), tracker.gameId(), aborted, e);
			throw e;
		}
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
