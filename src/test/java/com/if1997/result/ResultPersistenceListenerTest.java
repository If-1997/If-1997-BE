package com.if1997.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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

	private static final String GAME_ID = "game-1";
	private static final Instant STARTED_AT = Instant.parse("2026-01-01T00:00:00Z");
	private static final Instant FINISHED_AT = Instant.parse("2026-01-01T01:00:00Z");

	private StubGameResultView gameResultView;
	private StubMarketView marketView;
	private StubLedgerView ledgerView;
	private RecordingGameRecordWriter writer;
	private MutableClock clock;
	private ResultPersistenceListener listener;

	@BeforeEach
	void setUp() {
		gameResultView = new StubGameResultView();
		marketView = new StubMarketView();
		ledgerView = new StubLedgerView();
		writer = new RecordingGameRecordWriter();
		clock = new MutableClock(STARTED_AT);
		listener = new ResultPersistenceListener(gameResultView, marketView, ledgerView, writer, clock);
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
	}

	@Test
	void 정상_종료인데_아직_결과가_없으면_아무것도_저장하지_않는다() {
		TestRoom room = TestRoom.withSeats(GameMode.MULTI, 0);
		listener.onGameStart(room, GAME_ID);

		listener.onGameEnd(room, false);

		assertThat(writer.finishedCalls()).isEmpty();
		assertThat(writer.abortedCalls()).isEmpty();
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
	void 계속_실패하면_정해진_횟수만큼_재시도한_뒤_예외가_전파돼_호출하는_쪽의_로그에_남는다() {
		TestRoom room = TestRoom.withSeats(GameMode.MULTI, 0, 1);
		CountingWriter failing = new CountingWriter(Integer.MAX_VALUE);
		listener = new ResultPersistenceListener(gameResultView, marketView, ledgerView, failing, clock);
		listener.onGameStart(room, GAME_ID);

		assertThatThrownBy(() -> listener.onGameEnd(room, true)).hasMessage("DB 장애");

		assertThat(failing.attempts()).isEqualTo(ResultPersistenceListener.MAX_SAVE_ATTEMPTS);
	}

	@Test
	void 일시적으로_실패해도_재시도_중_성공하면_그대로_저장된다() {
		TestRoom room = TestRoom.withSeats(GameMode.MULTI, 0, 1);
		CountingWriter flaky = new CountingWriter(ResultPersistenceListener.MAX_SAVE_ATTEMPTS - 1);
		listener = new ResultPersistenceListener(gameResultView, marketView, ledgerView, flaky, clock);
		listener.onGameStart(room, GAME_ID);

		listener.onGameEnd(room, true);

		assertThat(flaky.attempts()).isEqualTo(ResultPersistenceListener.MAX_SAVE_ATTEMPTS);
		assertThat(flaky.succeeded()).isTrue();
	}

	/** failUntilAttempt번째 시도까지는 실패하고, 그다음부터는 성공한다. */
	private static final class CountingWriter implements GameRecordWriter {

		private final int failUntilAttempt;
		private int attempts = 0;
		private boolean succeeded = false;

		CountingWriter(int failUntilAttempt) {
			this.failUntilAttempt = failUntilAttempt;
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
				throw new RuntimeException("DB 장애");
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
	}
}
