package com.if1997.result;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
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
		Trade trade = new Trade(0, 1, null, "NEULBOM", Side.BUY, 10, 10_000L, 100L, false);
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

	@Test
	void 저장은_방_락_안에서_한다() {
		TestRoom room = TestRoom.withSeats(GameMode.MULTI, 0, 1);
		List<Boolean> lockedWhenCalled = new ArrayList<>();
		GameRecordWriter checking = new GameRecordWriter() {
			@Override
			public void saveFinished(GameResult result, long seed, List<Trade> trades, Instant startedAt,
					Instant finishedAt) {
				lockedWhenCalled.add(room.isLockedByCurrentThread());
			}

			@Override
			public void saveAbortedMulti(String gameId, GameMode mode, Instant startedAt, Instant finishedAt) {
				lockedWhenCalled.add(room.isLockedByCurrentThread());
			}
		};
		listener = new ResultPersistenceListener(gameResultView, marketView, ledgerView, checking, clock);
		listener.onGameStart(room, GAME_ID);

		listener.onGameEnd(room, true);

		assertThat(lockedWhenCalled).containsExactly(true);
	}
}
