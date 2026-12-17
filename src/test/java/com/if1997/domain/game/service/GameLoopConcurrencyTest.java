package com.if1997.domain.game.service;

import static com.if1997.domain.game.service.GameLoopFixture.NEWS;
import static com.if1997.domain.game.service.GameLoopFixture.guest;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.if1997.contract.model.Phase;
import com.if1997.domain.game.dto.event.PhaseChangedPayload;
import com.if1997.domain.room.service.Room;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

/** 타이머와 요청이 같은 순간에 와도 단계가 한 번만 넘어가는지 (F4-3, PRD "실시간과 정합성"). */
class GameLoopConcurrencyTest {

	private static final int ROUNDS = 300;

	private final ExecutorService executor = Executors.newFixedThreadPool(4);

	@AfterEach
	void tearDown() {
		executor.shutdownNow();
	}

	/** 모든 작업을 한 신호에 동시에 출발시키고, 결과(성공이면 null, 실패면 예외)를 돌려준다. */
	private List<Throwable> runTogether(List<Runnable> actions) throws Exception {
		CountDownLatch start = new CountDownLatch(1);
		List<Future<?>> futures = new ArrayList<>();
		for (Runnable action : actions) {
			futures.add(executor.submit((Callable<Void>) () -> {
				start.await();
				action.run();
				return null;
			}));
		}
		start.countDown();
		List<Throwable> results = new ArrayList<>();
		for (Future<?> future : futures) {
			try {
				future.get(5, TimeUnit.SECONDS);
				results.add(null);
			} catch (ExecutionException e) {
				results.add(e.getCause());
			}
		}
		return results;
	}

	private static long countPhase(GameLoopFixture f, int turn, Phase phase) {
		return f.sent(GameEvents.PHASE_CHANGED).stream()
				.map(sent -> (PhaseChangedPayload) sent.payload())
				.filter(change -> change.turn() == turn && change.phase() == phase)
				.count();
	}

	@Test
	void 사고팔기_타이머_만료와_마지막_준비_완료가_동시에_와도_턴은_한_번만_넘어간다() throws Exception {
		for (int round = 0; round < ROUNDS; round++) {
			GameLoopFixture f = new GameLoopFixture();
			String gameId = f.startMulti(2);
			f.timer.advance(NEWS);
			f.ready(gameId, 0, "r0", true);
			GameLoopState state = f.state(gameId);
			long versionBefore = f.roomOf(gameId).withLock(state::phaseVersion);
			f.clock.set(f.roomOf(gameId).withLock(state::phaseEndsAt));
			ManualGameTimer.Task tradingTimer = f.timer.takeNext();

			List<Throwable> results = runTogether(List.of(
					tradingTimer::run,
					() -> f.service.ready(guest("1"), gameId, "r1", 1, true)));

			Throwable readyResult = results.get(1);
			if (readyResult != null) {
				// 타이머가 먼저 넘겼으면 준비 완료는 이미 닫힌 사고팔기를 본다.
				assertThat(((ApiException) readyResult).errorCode()).isEqualTo(ErrorCode.PHASE_CLOSED);
			}
			assertThat(results.get(0)).isNull();
			assertThat(f.state(gameId).phase()).isEqualTo(Phase.PLAYBACK);
			assertThat(f.roomOf(gameId).withLock(state::phaseVersion)).isEqualTo(versionBefore + 1);
			assertThat(countPhase(f, 1, Phase.PLAYBACK)).isEqualTo(1);
			assertThat(f.calls).filteredOn("6:phase:1:PLAYBACK"::equals).hasSize(1);
			assertThat(f.timer.pending()).hasSize(1); // 지켜보기 1주차 틱 하나만 걸려 있다
		}
	}

	@Test
	void 네_명이_동시에_준비_완료를_눌러도_사고팔기는_한_번만_끝난다() throws Exception {
		for (int round = 0; round < ROUNDS; round++) {
			GameLoopFixture f = new GameLoopFixture();
			String gameId = f.startMulti(4);
			f.timer.advance(NEWS);

			List<Runnable> presses = new ArrayList<>();
			for (int seat = 0; seat < 4; seat++) {
				int s = seat;
				presses.add(() -> f.service.ready(s == 0 ? GameLoopFixture.host() : guest(String.valueOf(s)), gameId, "r" + s, 1, true));
			}
			List<Throwable> results = runTogether(presses);

			assertThat(results).containsOnlyNulls();
			assertThat(f.sent(GameEvents.READY_UPDATED)).hasSize(4);
			assertThat(countPhase(f, 1, Phase.PLAYBACK)).isEqualTo(1);
			assertThat(f.state(gameId).phase()).isEqualTo(Phase.PLAYBACK);
		}
	}

	@Test
	void 같은_준비_완료_요청이_동시에_두_번_와도_한_번만_반영된다() throws Exception {
		for (int round = 0; round < ROUNDS; round++) {
			GameLoopFixture f = new GameLoopFixture();
			String gameId = f.startMulti(3);
			f.timer.advance(NEWS);

			List<Throwable> results = runTogether(List.of(
					() -> f.service.ready(GameLoopFixture.host(), gameId, "same", 1, true),
					() -> f.service.ready(GameLoopFixture.host(), gameId, "same", 1, true)));

			assertThat(results).containsOnlyNulls();
			assertThat(f.sent(GameEvents.READY_UPDATED)).hasSize(1);
		}
	}

	@Test
	void 방장이_시작을_동시에_두_번_눌러도_게임은_하나만_생긴다() throws Exception {
		for (int round = 0; round < ROUNDS; round++) {
			GameLoopFixture f = new GameLoopFixture();
			Room room = f.multiRoom(2);

			List<Throwable> results = runTogether(List.of(
					() -> f.service.start(GameLoopFixture.host(), room.roomId()),
					() -> f.service.start(GameLoopFixture.host(), room.roomId())));

			assertThat(results).filteredOn(result -> result == null).hasSize(1);
			assertThat(results).filteredOn(result -> result != null).singleElement()
					.satisfies(e -> assertThat(((ApiException) e).errorCode())
							.isEqualTo(ErrorCode.GAME_ALREADY_STARTED));
			assertThat(f.sent(GameEvents.GAME_STARTED)).hasSize(1);
			assertThat(countPhase(f, 1, Phase.NEWS)).isEqualTo(1);
		}
	}

	@Test
	void concurrentJoinAndStartCannotAdmitAnUnreadyPlayerIntoAGame() throws Exception {
		for (int round = 0; round < ROUNDS; round++) {
			GameLoopFixture f = new GameLoopFixture();
			Room room = f.multiRoom(2);
			f.roomService.changeCapacity(GameLoopFixture.host(), room.roomId(), 3);
			List<Throwable> results = runTogether(List.of(
					() -> f.roomService.joinByInviteCode(GameLoopFixture.guest("2"), room.inviteCode()),
					() -> f.service.start(GameLoopFixture.host(), room.roomId())));
			assertThat(results).filteredOn(result -> result == null).hasSize(1);
			if (room.isPlaying()) {
				assertThat(room.seats()).hasSize(2);
				assertThat(((ApiException) results.getFirst()).errorCode()).isEqualTo(ErrorCode.GAME_ALREADY_STARTED);
			} else {
				assertThat(room.seats()).hasSize(3);
				assertThat(((ApiException) results.getLast()).errorCode()).isEqualTo(ErrorCode.PLAYERS_NOT_READY);
			}
		}
	}
}
