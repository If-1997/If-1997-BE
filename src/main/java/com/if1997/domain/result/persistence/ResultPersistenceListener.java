package com.if1997.domain.result.persistence;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Executor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import io.micrometer.core.instrument.MeterRegistry;

import com.if1997.contract.game.PhaseListener;
import com.if1997.contract.game.PhaseListenerOrder;
import com.if1997.contract.ledger.LedgerView;
import com.if1997.contract.market.MarketView;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.GameResult;
import com.if1997.contract.model.Phase;
import com.if1997.contract.model.PrincipalType;
import com.if1997.contract.model.Trade;
import com.if1997.contract.result.GameResultView;
import com.if1997.contract.result.PendingGameResults;
import com.if1997.contract.room.RoomContext;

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
 * <p><b>DB 쓰기는 호출하는 스레드(게임 타이머)에서 바로 하지 않는다.</b> {@code ExecutorGameTimer}는 서버
 * 전체 방이 나눠 쓰는 스레드 4개짜리 풀이라, 그 스레드 안에서 DB 왕복(+재시도 대기)을 동기로 하면 DB가
 * 잠깐 느려지기만 해도 그 풀이 전부 막혀 전혀 관련 없는 다른 방들의 NEWS/TRADING/PLAYBACK 타이머까지
 * 멎는다(리뷰에서 지적됨 — 처음엔 "그 방만 막힌다"고 적었는데 실제로는 서버 전체였다). 그래서 실제 저장은
 * {@link #saveExecutor}로 넘기고, onGameEnd는 필요한 값(seed, trades, 결과)만 메모리에서 빠르게 모아
 * 바로 돌아간다 — 그 값들은 아직 상태가 남아 있는 지금(order 1000, 제일 마지막) 안전하게 읽을 수 있다.
 *
 * <p><b>재시도는 "분명히 다시 해도 똑같이 실패할" 것만 빼고 전부 한다.</b> 처음엔 반대로, "일시적이라고
 * 알려진 예외 종류"만 허용 목록으로 골라 재시도했다({@code TransientDataAccessException},
 * {@code CannotCreateTransactionException}). 그런데 커넥션이 끊기는 장애는 JDBC 드라이버·DB마다
 * Spring이 어떤 예외 타입으로 번역하는지가 다르고, 심지어 {@code DataAccessResourceFailureException}처럼
 * 이름은 "자원 실패"인데 Spring 분류상 {@code NonTransientDataAccessException}(일시적이지 않음)인
 * 경우도 있다 — 허용 목록 방식은 이런 걸 놓치기 쉽다(리뷰에서 지적됨). 그래서 거꾸로, 우리가 실제로
 * "다시 해도 절대 안 될 것"이라고 아는 {@link DataIntegrityViolationException}(제약 위반)만 재시도
 * 대상에서 뺀다 — 나머지는 전부 재시도한다. 모르는 예외까지 재시도하는 비용(최대 수백ms, 전용 스레드)이
 * 진짜 일시적 장애를 놓치고 기록을 영구히 잃는 비용보다 훨씬 싸다.
 *
 * <p><b>9(순위·결과)가 먼저 실패한 경우는 재시도하지 않는다.</b> 9의 {@code onGameEnd}가 먼저 실패하면
 * {@link GameResultView}에 결과가 안 남고, 9는 실패해도 자기 상태를 지운다 — 즉 그 결과는 나중에도
 * 영원히 나타나지 않는다. 그래서 10a가 결과를 못 찾으면 재시도하지 않고 바로 실패로 남긴다(괜히
 * {@link #saveExecutor} 스레드를 붙잡지 않는다) — 이전에는 이 경우를 WARN 로그만 남기고 "정상 종료"로
 * 취급해 버려서, 9가 먼저 실패하면 10a의 재시도도 전혀 작동하지 않는 사각지대가 있었다(리뷰에서 지적됨).
 *
 * <p><b>"실패로 남기기 전에, 정말 실패했는지 한 번 더 확인한다."</b> games.id는 DB가 생성하는 게 아니라
 * 애플리케이션이 미리 정한 UUID라 멱등성이 없다 — 1차 시도가 실제로는 커밋됐는데 그 확인 응답만
 * 타임아웃(재시도 대상)났다면, 재시도는 같은 내용을 다시 insert하다가 제약 위반(재시도 대상 아님)으로
 * 바로 포기해 버린다. 실제로는 저장됐는데 "기록이 남지 않는다"는 거짓 ERROR가 찍히는 셈이다(리뷰에서
 * 지적됨) — 그래서 포기하기 전에 {@link GameRecordWriter#alreadySaved}로 games 행이 실제로 있는지
 * 한 번 더 확인하고, 있으면 ERROR 대신 "실은 이미 저장됐다"로 바로잡아 로그를 남긴다.
 *
 * <p><b>비동기 람다는 꼭 필요한 값만 들고 간다.</b> {@link #saveExecutor}로 넘기는 람다는 {@code roomId}
 * (문자열)만 캡처한다 — 재시도가 끝날 때까지 살아있는 {@link RoomContext} 전체를 붙잡아 둘 이유가 없다.
 * 같은 이유로 {@link #abortedSaveAction}도 {@link #finishedSaveAction}과 똑같이 {@code room.mode()}를
 * 람다 밖(동기 구간)에서 미리 읽어 둔다 — 람다 안에서 늦게 읽으면, 지금은 mode가 안 바뀌어 안전해도
 * 나중에 모드가 바뀔 수 있는 기능이 생기면 레이스가 생길 자리였다(둘 다 리뷰에서 지적됨).
 *
 * <p><b>정상 종료된 방의 6·8 상태도 10a가 대신 정리한다.</b> {@link com.if1997.domain.market.service.MarketPhaseListener}와
 * {@link com.if1997.domain.ledger.service.LedgerPhaseListener}는 정상 종료된 방의 상태를 스스로 안 지운다 — 9·10a가
 * 끝날 때까지 읽어야 하기 때문이다. {@code PhaseListener}엔 "모든 리스너가 끝난 뒤" 훅이 없어서, 제일
 * 마지막인 10a가 다 읽은 직후(비동기 저장을 보내기 전, 동기 구간에서) {@link MarketView#release}/
 * {@link LedgerView#release}로 대신 정리한다 — 그렇지 않으면 정상 종료된 방이 쌓일 때마다 두 상태가
 * 서버가 떠 있는 동안 계속 메모리에 남는다(리뷰에서 지적됨).
 *
 * <p><b>알려진 한계 (이번 이슈 범위 밖, 후속 이슈로 제안)</b>
 * <ul>
 * <li>{@link #saveExecutor}가 DB 장애 동안 계속 쌓이는 상황(아주 많은 방이 동시에 끝나는 경우)까지는
 * 막지 않는다 — 이 프로젝트 규모(방 최대 10명)에서는 현실적인 위험이 아니라고 보고 범위에서 뺐다.
 * <li>더 확실한 보장(저장소에 쌓아 뒀다가 나중에 다시 트는 아웃박스류)은 인프라 변경이라 범위 밖이다.
 * </ul>
 */
@Service
@Order(PhaseListenerOrder.RESULT_STORE)
public class ResultPersistenceListener implements PhaseListener, PendingGameResults {

	private static final Logger log = LoggerFactory.getLogger(ResultPersistenceListener.class);
	/** 일시적 DB 문제(커넥션 풀 고갈, 타임아웃 등)가 넘어갈 때까지 짧게 재시도하는 최대 횟수. */
	static final int MAX_SAVE_ATTEMPTS = 3;
	private static final Duration RETRY_BACKOFF = Duration.ofMillis(50);

	private final GameResultView gameResultView;
	private final MarketView marketView;
	private final LedgerView ledgerView;
	private final GameRecordWriter writer;
	private final Clock clock;
	private final Executor saveExecutor;
	// 방 배정은 onGameEnd 호출 전에 풀리므로 시작 시 등록한다. 이전 판 저장 중 새 판도 시작할 수 있다.
	private final ConcurrentMap<String, Set<String>> pendingByMember = new ConcurrentHashMap<>();
	private final ConcurrentMap<String, GameTracker> trackersByRoomId = new ConcurrentHashMap<>();
	private final MeterRegistry registry;

	public ResultPersistenceListener(GameResultView gameResultView, MarketView marketView, LedgerView ledgerView,
			GameRecordWriter writer, Clock clock, @Qualifier("resultSaveExecutor") Executor saveExecutor,
			MeterRegistry registry) {
		this.gameResultView = gameResultView;
		this.marketView = marketView;
		this.ledgerView = ledgerView;
		this.writer = writer;
		this.clock = clock;
		this.saveExecutor = saveExecutor;
		this.registry = registry;
		// 0으로 미리 등록해 둔다 — 안 그러면 첫 발생이 Prometheus increase()에 안 잡힌다(AI 리뷰 지적).
		for (String reason : List.of("ranking_failed", "retry_exhausted", "non_retryable")) {
			registry.counter("game.result.save.failed", "reason", reason);
		}
		registry.counter("game.request.orphaned", "listener", "ResultPersistenceListener", "event", "gameEnd");
	}

	@Override
	public void onGameStart(RoomContext room, String gameId) {
		var members = room.seats().stream()
				.filter(seat -> seat.principal().type() == PrincipalType.USER)
				.map(seat -> seat.principal().id()).distinct().toList();
		var tracker = new GameTracker(gameId, Instant.now(clock), members);
		var previous = trackersByRoomId.put(room.roomId(), tracker);
		if (previous != null) release(previous);
		members.forEach(id -> pendingByMember.compute(id, (key, games) -> {
			if (games == null) games = new HashSet<>();
			games.add(gameId);
			return games;
		}));
	}

	@Override
	public void onGameStartFailed(RoomContext room) {
		var tracker = trackersByRoomId.remove(room.roomId());
		if (tracker != null) release(tracker);
	}

	@Override
	public boolean hasPending(String memberId) {
		return pendingByMember.containsKey(memberId);
	}

	private void release(GameTracker tracker) {
		tracker.members().forEach(id -> pendingByMember.computeIfPresent(id, (key, games) -> {
			games.remove(tracker.gameId());
			return games.isEmpty() ? null : games;
		}));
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
			registry.counter("game.request.orphaned", "listener", "ResultPersistenceListener", "event", "gameEnd")
					.increment();
			log.warn("시작하지 않은 게임의 종료 요청: roomId={}, aborted={}", room.roomId(), aborted);
			return;
		}
		String roomId = room.roomId();
		// 저장 생략, 결과 수집 실패, 실행기 거절 시에도 해당 판의 표시만 한 번 해제한다.
		try {
			Instant finishedAt = Instant.now(clock);
			Runnable save = aborted
					? abortedSaveAction(room, tracker, finishedAt)
					: finishedSaveAction(room, tracker, finishedAt);
			if (save == null) {
				release(tracker);
				return;
			}
			saveExecutor.execute(() -> {
				try {
					saveWithRetry(save, roomId, tracker, aborted);
				} finally {
					release(tracker);
				}
			});
		} catch (RuntimeException | Error failure) {
			release(tracker);
			throw failure;
		}
	}

	/**
	 * 혼자 하기 방치 정리는 저장하지 않는다 (PRD) — 그 판단은 빨라서 바로 한다, DB까지 갈 필요가 없다.
	 * mode는 {@link #finishedSaveAction}처럼 지금(동기 구간) 미리 읽어 둔다 — 람다 안에서 나중에(재시도
	 * 도중) 읽으면 지금은 mode가 안 바뀌어 안전해도, 나중에 모드가 바뀔 수 있는 기능이 생기면 레이스가
	 * 생길 자리였다(리뷰에서 지적됨).
	 */
	private Runnable abortedSaveAction(RoomContext room, GameTracker tracker, Instant finishedAt) {
		GameMode mode = room.mode();
		if (mode == GameMode.SINGLE) {
			return null;
		}
		return () -> writer.saveAbortedMulti(tracker.gameId(), mode, tracker.startedAt(), finishedAt);
	}

	/**
	 * 저장에 필요한 값(결과·seed·거래 내역)은 지금(아직 6·8의 상태가 남아 있는 시점) 메모리에서 빠르게
	 * 모아 둔다 — 실제 DB 쓰기만 {@link #saveExecutor}로 늦춰 보내고, 그 사이 상태가 사라질 걱정은 안
	 * 해도 된다.
	 */
	private Runnable finishedSaveAction(RoomContext room, GameTracker tracker, Instant finishedAt) {
		String roomId = room.roomId();
		Optional<GameResult> result = gameResultView.result(tracker.gameId());
		if (result.isEmpty()) {
			registry.counter("game.result.save.failed", "reason", "ranking_failed").increment();
			log.error("정상 종료했지만 순위·결과(9)가 먼저 실패해 결과가 없다 — 이 판의 기록은 남지 않는다: "
					+ "roomId={}, gameId={}", roomId, tracker.gameId());
			releaseMarketAndLedgerState(roomId);
			return null;
		}
		long seed = marketView.seed(roomId);
		List<Trade> trades = ledgerView.trades(roomId);
		// 6(시장)·8(장부)는 정상 종료된 방의 상태를 9·10a가 다 읽을 때까지 남겨 둔다 — 제일 마지막인
		// 10a가 다 읽은 지금, 더는 아무도 안 읽으므로 정리한다(리뷰에서 지적됨 — 전엔 아무도 안 지워
		// 서버가 떠 있는 동안 방마다 계속 쌓였다). DB 쓰기가 나중에(비동기로) 실패해도 이 메모리 정리와는
		// 무관하다 — 이미 다 읽었으니 여기서 지워도 안전하다.
		releaseMarketAndLedgerState(roomId);
		return () -> writer.saveFinished(result.get(), seed, trades, tracker.startedAt(), finishedAt);
	}

	private void releaseMarketAndLedgerState(String roomId) {
		marketView.release(roomId);
		ledgerView.release(roomId);
	}

	private void saveWithRetry(Runnable save, String roomId, GameTracker tracker, boolean aborted) {
		for (int attempt = 1; attempt <= MAX_SAVE_ATTEMPTS; attempt++) {
			try {
				save.run();
				return;
			} catch (RuntimeException e) {
				boolean retryable = isRetryable(e);
				if (!retryable || attempt == MAX_SAVE_ATTEMPTS) {
					if (isActuallyAlreadySaved(tracker.gameId())) {
						log.warn("게임 결과 저장 실패로 보였지만 실제로는 이미 저장돼 있었다(거짓 경보): "
								+ "roomId={}, gameId={}, aborted={}", roomId, tracker.gameId(), aborted, e);
						return;
					}
					registry.counter("game.result.save.failed",
							"reason", retryable ? "retry_exhausted" : "non_retryable").increment();
					log.error("게임 결과 저장 실패({}) — 이 판의 기록은 남지 않는다: roomId={}, gameId={}, aborted={}",
							retryable ? attempt + "번 재시도 모두 실패" : "재시도 대상이 아닌 오류", roomId,
							tracker.gameId(), aborted, e);
					return;
				}
				log.warn("게임 결과 저장 실패, {}번째 재시도 예정: roomId={}, gameId={}, aborted={}", attempt + 1,
						roomId, tracker.gameId(), aborted, e);
				sleep(RETRY_BACKOFF);
			}
		}
	}

	private boolean isRetryable(RuntimeException e) {
		return !(e instanceof DataIntegrityViolationException);
	}

	/**
	 * 실패로 단정하기 전에 확인하는 호출(alreadySaved)도 같은 DB 장애로 똑같이 실패할 수 있다 — 여기서
	 * 예외가 새어나가면 saveWithRetry를 부른 saveExecutor 작업 전체가 조용히 끝나 버려서, 원래 남겨야 할
	 * "이 판의 기록은 남지 않는다" ERROR 로그조차 사라진다(리뷰에서 지적됨). 그래서 확인 자체가 실패하면
	 * "저장 안 된 것으로 간주"하고 원래 ERROR 로그로 넘어가게, 예외를 여기서 끊는다.
	 */
	private boolean isActuallyAlreadySaved(String gameId) {
		try {
			return writer.alreadySaved(gameId);
		} catch (RuntimeException e) {
			log.warn("저장 성공 여부 확인(alreadySaved)도 실패했다 — 저장 안 된 것으로 간주한다: gameId={}", gameId, e);
			return false;
		}
	}

	private void sleep(Duration duration) {
		try {
			Thread.sleep(duration.toMillis());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	private record GameTracker(String gameId, Instant startedAt, List<String> members) {
	}
}
