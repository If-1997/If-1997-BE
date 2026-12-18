package com.if1997.domain.result.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.Executor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.transaction.CannotCreateTransactionException;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.model.BoomSector;
import com.if1997.contract.model.CrisisSeverity;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.GameResult;
import com.if1997.contract.model.Outcome;
import com.if1997.contract.model.PlayerResult;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.contract.model.RecoverySpeed;
import com.if1997.contract.model.Reveal;
import com.if1997.contract.model.Scenario;
import com.if1997.contract.model.Side;
import com.if1997.contract.model.Trade;

class ResultPersistenceListenerTest {

	/** 저장은 전용 스레드풀(resultSaveExecutor)로 넘어가는데, 테스트에서는 부르는 스레드에서 바로 돌려 동기로 본다. */
	private static final Executor DIRECT_EXECUTOR = Runnable::run;

	private static final String GAME_ID = "game-1";
	private static final Instant STARTED_AT = Instant.parse("2026-01-01T00:00:00Z");
	private static final Instant FINISHED_AT = Instant.parse("2026-01-01T01:00:00Z");

	private StubGameResultView gameResultView;
	private StubMarketView marketView;
	private StubLedgerView ledgerView;
	private RecordingGameRecordWriter writer;
	private MutableClock clock;
	private SimpleMeterRegistry registry;
	private ResultPersistenceListener listener;

	@BeforeEach
	void setUp() {
		gameResultView = new StubGameResultView();
		marketView = new StubMarketView();
		ledgerView = new StubLedgerView();
		writer = new RecordingGameRecordWriter();
		clock = new MutableClock(STARTED_AT);
		registry = new SimpleMeterRegistry();
		listener = newListener(writer);
	}

	private ResultPersistenceListener newListener(GameRecordWriter writer) {
		return new ResultPersistenceListener(gameResultView, marketView, ledgerView, writer, clock, DIRECT_EXECUTOR,
				registry);
	}

	private PlayerResult player(int seat) {
		Principal principal = new Principal(PrincipalType.GUEST, "guest-" + seat, "손님" + seat);
		return new PlayerResult(seat, principal, "손님" + seat, 1_000_000L, 1_000_000L, 1, Outcome.SURVIVED, true);
	}

	@Test
	void 정상_종료하면_결과와_seed와_거래_내역을_모아서_저장한다() {
		TestRoom room = TestRoom.withSeats(GameMode.MULTI, 0);
		GameResult result = new GameResult(GAME_ID, TestRoom.ROOM_ID, GameMode.MULTI,
				new Reveal(new Scenario(CrisisSeverity.STRONG, RecoverySpeed.SLOW, BoomSector.INTERNET), List.of()),
				List.of(player(0)));
		gameResultView.put(result);
		marketView.setSeed(777L);
		Trade trade = new Trade(0, 1, null, "NEULBOM", Side.BUY, 10, 10_000L, 100L, false, STARTED_AT);
		ledgerView.setTrades(List.of(trade));
		listener.onGameStart(room, GAME_ID);
		clock.setInstant(FINISHED_AT);

		listener.onGameEnd(room, false);

		assertThat(writer.abortedCalls()).isEmpty();
		assertThat(writer.finishedCalls()).singleElement().satisfies(call -> {
			assertThat(call.result()).isEqualTo(result);
			assertThat(call.seed()).isEqualTo(777L);
			assertThat(call.trades()).containsExactly(trade);
			assertThat(call.startedAt()).isEqualTo(STARTED_AT);
			assertThat(call.finishedAt()).isEqualTo(FINISHED_AT);
		});
		// 6(시장)·8(장부)는 정상 종료된 방의 상태를 스스로 안 지우므로, 10a가 다 읽은 뒤 대신 정리해야
		// 한다(리뷰에서 지적됨 — 전엔 아무도 안 지워 서버가 떠 있는 동안 계속 쌓였다).
		assertThat(marketView.releasedRoomId()).isEqualTo(TestRoom.ROOM_ID);
		assertThat(ledgerView.releasedRoomId()).isEqualTo(TestRoom.ROOM_ID);
	}

	/**
	 * 9(순위·결과)의 onGameEnd가 먼저 실패하면(예: 자산 계산 오버플로) GameResultView에 결과가 안 남는다 — 9는
	 * 실패해도 자기 상태를 지우므로 이 결과는 나중에도 나타나지 않는다. 10a는 재시도해도 소용없으니 바로
	 * 포기해야 한다(재시도하며 스레드를 붙잡지 않는다).
	 */
	@Test
	void 순위_결과_9가_먼저_실패해_결과가_없으면_재시도_없이_바로_포기한다() {
		TestRoom room = TestRoom.withSeats(GameMode.MULTI, 0);
		listener.onGameStart(room, GAME_ID);

		listener.onGameEnd(room, false);

		assertThat(writer.finishedCalls()).isEmpty();
		assertThat(writer.abortedCalls()).isEmpty();
		// 9가 먼저 실패해 저장은 포기하지만, 6·8의 메모리는 그래도 정리해야 한다 — 어차피 다시는 안 읽는다.
		assertThat(marketView.releasedRoomId()).isEqualTo(TestRoom.ROOM_ID);
		assertThat(ledgerView.releasedRoomId()).isEqualTo(TestRoom.ROOM_ID);
	}

	@Test
	void 중단되고_MULTI면_games만_ABORTED로_남긴다() {
		TestRoom room = TestRoom.withSeats(GameMode.MULTI, 0, 1);
		listener.onGameStart(room, GAME_ID);
		clock.setInstant(FINISHED_AT);

		listener.onGameEnd(room, true);

		assertThat(writer.finishedCalls()).isEmpty();
		assertThat(writer.abortedCalls()).singleElement().satisfies(call -> {
			assertThat(call.gameId()).isEqualTo(GAME_ID);
			assertThat(call.mode()).isEqualTo(GameMode.MULTI);
			assertThat(call.startedAt()).isEqualTo(STARTED_AT);
			assertThat(call.finishedAt()).isEqualTo(FINISHED_AT);
		});
	}

	@Test
	void 중단되고_혼자_하기면_아무것도_저장하지_않는다() {
		TestRoom room = TestRoom.withSeats(GameMode.SINGLE, 0);
		listener.onGameStart(room, GAME_ID);

		listener.onGameEnd(room, true);

		assertThat(writer.finishedCalls()).isEmpty();
		assertThat(writer.abortedCalls()).isEmpty();
	}

	@Test
	void 시작하지_않은_방의_종료_요청은_무시한다() {
		TestRoom room = TestRoom.withSeats(GameMode.MULTI, 0);

		listener.onGameEnd(room, false);
		listener.onGameEnd(room, true);

		assertThat(writer.finishedCalls()).isEmpty();
		assertThat(writer.abortedCalls()).isEmpty();
		// 모니터링(F15-2 #16, 이슈 #106): 놓친 요청도 지표로 남아야 운영 중 추적할 수 있다.
		assertThat(registry.get("game.request.orphaned")
				.tag("listener", "ResultPersistenceListener").tag("event", "gameEnd")
				.counter().count()).isEqualTo(2.0);
	}

	@Test
	void 끝나면_방의_추적_상태를_지워_뒤늦은_종료_요청은_무시한다() {
		TestRoom room = TestRoom.withSeats(GameMode.MULTI, 0, 1);
		listener.onGameStart(room, GAME_ID);
		listener.onGameEnd(room, true);

		listener.onGameEnd(room, true);

		assertThat(writer.abortedCalls()).hasSize(1);
	}

	/**
	 * 게임 루프(4)가 6·8·9·10a를 전부 하나의 방 락 안에서 순서대로 부른다 — 10a는 스스로 락을 잡지 않지만
	 * (DB 쓰기를 그 락 안에 묶어 두지 않으려고), 이미 락을 쥔 채로 불려도 문제없이 동작해야 한다.
	 */
	@Test
	void 이미_방_락을_쥔_채로_불려도_정상_동작한다() {
		TestRoom room = TestRoom.withSeats(GameMode.MULTI, 0, 1);
		listener.onGameStart(room, GAME_ID);
		clock.setInstant(FINISHED_AT);

		room.withLock(() -> {
			listener.onGameEnd(room, true);
			return null;
		});

		assertThat(writer.abortedCalls()).hasSize(1);
	}

	@Test
	void 일시적_오류는_재시도_중_성공하면_그대로_저장된다() {
		TestRoom room = TestRoom.withSeats(GameMode.MULTI, 0, 1);
		CountingWriter flaky = CountingWriter.failTransiently(ResultPersistenceListener.MAX_SAVE_ATTEMPTS - 1);
		listener = newListener(flaky);
		listener.onGameStart(room, GAME_ID);

		listener.onGameEnd(room, true);

		assertThat(flaky.attempts()).isEqualTo(ResultPersistenceListener.MAX_SAVE_ATTEMPTS);
		assertThat(flaky.succeeded()).isTrue();
	}

	@Test
	void 일시적_오류가_계속되면_정해진_횟수만큼만_재시도하고_포기한다() {
		TestRoom room = TestRoom.withSeats(GameMode.MULTI, 0, 1);
		CountingWriter alwaysFailing = CountingWriter.failTransiently(Integer.MAX_VALUE);
		listener = newListener(alwaysFailing);
		listener.onGameStart(room, GAME_ID);

		listener.onGameEnd(room, true);

		assertThat(alwaysFailing.attempts()).isEqualTo(ResultPersistenceListener.MAX_SAVE_ATTEMPTS);
		assertThat(alwaysFailing.succeeded()).isFalse();
	}

	/**
	 * 제약 위반({@code DataIntegrityViolationException})처럼 다시 해도 똑같이 실패할 게 확실한 오류만
	 * 재시도 대상에서 뺀다 — 한 번 실패하면 바로 포기해야 한다, 저장 전용 스레드를 괜히 붙잡지 않는다.
	 */
	@Test
	void 제약_위반은_재시도하지_않고_한_번만에_포기한다() {
		TestRoom room = TestRoom.withSeats(GameMode.MULTI, 0, 1);
		CountingWriter nonTransient = CountingWriter.failNonTransiently();
		listener = newListener(nonTransient);
		listener.onGameStart(room, GAME_ID);

		listener.onGameEnd(room, true);

		assertThat(nonTransient.attempts()).isEqualTo(1);
		assertThat(nonTransient.succeeded()).isFalse();
	}

	/**
	 * 연결이 끊기는 장애는 Spring/드라이버가 어떤 예외로 번역하는지 제각각이고, 이름이 "자원 실패"인
	 * {@code DataAccessResourceFailureException}조차 Spring 분류상 비일시적(NonTransient)이다 — 예전처럼
	 * "일시적이라고 알려진 예외만" 허용 목록으로 재시도했다면 이 경우를 놓쳤을 것이다(리뷰에서 지적됨).
	 * 지금은 제약 위반이 아닌 한 전부 재시도하므로 이것도 재시도돼야 한다.
	 */
	@Test
	void 연결이_끊기는_장애도_제약_위반이_아니므로_재시도한다() {
		TestRoom room = TestRoom.withSeats(GameMode.MULTI, 0, 1);
		CountingWriter connectionLost =
				CountingWriter.failWithConnectionLost(ResultPersistenceListener.MAX_SAVE_ATTEMPTS - 1);
		listener = newListener(connectionLost);
		listener.onGameStart(room, GAME_ID);

		listener.onGameEnd(room, true);

		assertThat(connectionLost.attempts()).isEqualTo(ResultPersistenceListener.MAX_SAVE_ATTEMPTS);
		assertThat(connectionLost.succeeded()).isTrue();
	}

	/**
	 * games.id는 멱등성이 없는 수동 할당 UUID다 — 1차 시도가 실제로는 커밋됐는데 응답만 타임아웃나면, 재시도가
	 * 같은 내용을 다시 insert하다가 제약 위반(재시도 대상 아님)으로 "기록이 안 남았다"고 잘못 포기할 수
	 * 있다. 포기하기 전에 writer.alreadySaved()로 다시 확인해서, 실제로는 저장돼 있으면 거짓 경보로 처리한다.
	 */
	@Test
	void 사실은_이미_저장됐는데_실패로_보이면_거짓_경보로_처리하고_포기하지_않는다() {
		TestRoom room = TestRoom.withSeats(GameMode.MULTI, 0, 1);
		CountingWriter actuallySaved = CountingWriter.failNonTransiently();
		actuallySaved.setAlreadySaved(true);
		listener = newListener(actuallySaved);
		listener.onGameStart(room, GAME_ID);

		listener.onGameEnd(room, true);

		assertThat(actuallySaved.attempts()).isEqualTo(1);
	}

	/**
	 * {@code @Transactional}이 커넥션 자체를 못 얻으면 나는 예외라 DAO 계층의 {@code TransientDataAccessException}이
	 * 아니다 — 커넥션 풀 고갈이라는 가장 흔한 DB 장애 모양인데도, 이걸 놓치면 재시도 자체가 안 된다
	 * (리뷰에서 지적됨). 이것도 재시도 대상이어야 한다.
	 */
	@Test
	void 커넥션을_못_얻는_오류도_재시도_대상이다() {
		TestRoom room = TestRoom.withSeats(GameMode.MULTI, 0, 1);
		CountingWriter cannotConnect =
				CountingWriter.failWithCannotCreateTransaction(ResultPersistenceListener.MAX_SAVE_ATTEMPTS - 1);
		listener = newListener(cannotConnect);
		listener.onGameStart(room, GAME_ID);

		listener.onGameEnd(room, true);

		assertThat(cannotConnect.attempts()).isEqualTo(ResultPersistenceListener.MAX_SAVE_ATTEMPTS);
		assertThat(cannotConnect.succeeded()).isTrue();
	}

	/**
	 * 포기하기 직전의 확인 호출(alreadySaved)도 같은 DB 장애로 똑같이 실패할 수 있다 — 거기서 예외가
	 * 새어나가면 saveWithRetry 전체가 조용히 끝나 버려서, 원래 남겨야 할 "기록이 남지 않는다" ERROR
	 * 로그조차 사라진다(리뷰에서 지적됨). 이 테스트는 onGameEnd가 그런 상황에서도 예외 없이(=로그가
	 * 사라지지 않고 정상 경로로) 끝나는지 확인한다.
	 */
	@Test
	void 확인_호출_자체가_실패해도_onGameEnd는_예외_없이_끝난다() {
		TestRoom room = TestRoom.withSeats(GameMode.MULTI, 0, 1);
		CountingWriter confirmAlsoFails = CountingWriter.failNonTransiently();
		confirmAlsoFails.setAlreadySavedThrows(true);
		listener = newListener(confirmAlsoFails);
		listener.onGameStart(room, GAME_ID);

		listener.onGameEnd(room, true);

		assertThat(confirmAlsoFails.attempts()).isEqualTo(1);
	}

	/** failUntilAttempt번째 시도까지는 실패하고, 그다음부터는 성공한다. */
	private static final class CountingWriter implements GameRecordWriter {

		private enum FailureKind { TRANSIENT_DAO, CANNOT_CREATE_TRANSACTION, CONNECTION_LOST, CONSTRAINT_VIOLATION }

		private final int failUntilAttempt;
		private final FailureKind failureKind;
		private boolean actuallyAlreadySaved;
		private boolean alreadySavedThrows;
		private int attempts = 0;
		private boolean succeeded = false;

		private CountingWriter(int failUntilAttempt, FailureKind failureKind) {
			this.failUntilAttempt = failUntilAttempt;
			this.failureKind = failureKind;
		}

		static CountingWriter failTransiently(int failUntilAttempt) {
			return new CountingWriter(failUntilAttempt, FailureKind.TRANSIENT_DAO);
		}

		static CountingWriter failWithCannotCreateTransaction(int failUntilAttempt) {
			return new CountingWriter(failUntilAttempt, FailureKind.CANNOT_CREATE_TRANSACTION);
		}

		static CountingWriter failWithConnectionLost(int failUntilAttempt) {
			return new CountingWriter(failUntilAttempt, FailureKind.CONNECTION_LOST);
		}

		static CountingWriter failNonTransiently() {
			return new CountingWriter(Integer.MAX_VALUE, FailureKind.CONSTRAINT_VIOLATION);
		}

		void setAlreadySaved(boolean actuallyAlreadySaved) {
			this.actuallyAlreadySaved = actuallyAlreadySaved;
		}

		void setAlreadySavedThrows(boolean alreadySavedThrows) {
			this.alreadySavedThrows = alreadySavedThrows;
		}

		int attempts() {
			return attempts;
		}

		boolean succeeded() {
			return succeeded;
		}

		private void attempt() {
			attempts++;
			if (attempts <= failUntilAttempt) {
				switch (failureKind) {
					case TRANSIENT_DAO -> throw new TransientDataAccessResourceException("DB 장애(일시적)");
					case CANNOT_CREATE_TRANSACTION ->
							throw new CannotCreateTransactionException("커넥션을 못 얻음");
					case CONNECTION_LOST -> throw new DataAccessResourceFailureException("연결 끊김(비일시적으로 분류됨)");
					case CONSTRAINT_VIOLATION -> throw new DataIntegrityViolationException("제약 위반");
				}
			}
			succeeded = true;
		}

		@Override
		public void saveFinished(GameResult result, long seed, List<Trade> trades, Instant startedAt,
				Instant finishedAt) {
			attempt();
		}

		@Override
		public void saveAbortedMulti(String gameId, GameMode mode, Instant startedAt, Instant finishedAt) {
			attempt();
		}

		@Override
		public boolean alreadySaved(String gameId) {
			if (alreadySavedThrows) {
				throw new CannotCreateTransactionException("확인 호출도 커넥션을 못 얻음");
			}
			return actuallyAlreadySaved;
		}
	}
}
