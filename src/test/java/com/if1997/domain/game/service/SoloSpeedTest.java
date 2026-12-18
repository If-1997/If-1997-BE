package com.if1997.domain.game.service;

import static com.if1997.domain.game.service.GameLoopFixture.guest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.model.Phase;
import com.if1997.contract.room.RoomContext;
import com.if1997.domain.engine.ScenarioConfig;
import com.if1997.domain.game.dto.response.GameLoopSnapshot;
import com.if1997.domain.room.service.RoomStatus;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

class SoloSpeedTest extends GameLoopFixture {
	private String startSolo() {
		return service.start(guest("0"), singleRoom().roomId());
	}

	@Test
	@DisplayName("주차 처리에 실패하면 성공한 리스너를 반복하지 않고 실패한 리스너부터 재시도한다")
	void retryContinuesWithFailedListenerOnly() {
		var ledger = new RecordingPhaseListener.Ledger(calls) {
			private boolean failed;

			@Override
			public void onPlaybackTick(com.if1997.contract.room.RoomContext room, int turn, int week) {
				if (!failed) {
					failed = true;
					throw new IllegalStateException("retry");
				}
				super.onPlaybackTick(room, turn, week);
			}
		};
		var loop = new GameLoopService(roomRegistry, roomService, gameRegistry, broadcaster,
				java.util.List.of(new RecordingPhaseListener.Market(calls), ledger), timer, clock, PROPERTIES);
		String id = loop.start(guest("0"), singleRoom().roomId());
		loop.ready(guest("0"), id, "ready", 1, true);
		timer.advance(PLAYBACK);
		for (String prefix : java.util.List.of("6:tick:1:", "8:tick:1:")) {
			assertThat(calls.stream().filter(c -> c.startsWith(prefix)).toList())
					.isEqualTo(IntStream.rangeClosed(1, 52).mapToObj(w -> prefix + w).toList());
		}
	}

	@Test
	@DisplayName("같은 주차에 두 리스너가 연달아 실패해도 각각 세 번씩 재시도한다")
	void retriesEachListenerIndependently() {
		var market = new RecordingPhaseListener.Market(calls) {
			private int failures;

			@Override
			public void onPlaybackTick(com.if1997.contract.room.RoomContext room, int turn, int week) {
				if (week == 1 && failures++ < 3) {
					throw new IllegalStateException("market retry");
				}
				super.onPlaybackTick(room, turn, week);
			}
		};
		var ledger = new RecordingPhaseListener.Ledger(calls) {
			private int failures;

			@Override
			public void onPlaybackTick(com.if1997.contract.room.RoomContext room, int turn, int week) {
				if (week == 1 && failures++ < 3) {
					throw new IllegalStateException("ledger retry");
				}
				super.onPlaybackTick(room, turn, week);
			}
		};
		var loop = new GameLoopService(roomRegistry, roomService, gameRegistry, broadcaster,
				java.util.List.of(market, ledger), timer, clock, PROPERTIES);
		closeListeners.set(0, loop);
		String id = loop.start(guest("0"), singleRoom().roomId());
		loop.ready(guest("0"), id, "ready", 1, true);
		timer.advance(PLAYBACK.dividedBy(52));
		for (int delay : new int[] { 100, 200, 400, 100, 200, 400 }) {
			assertThat(timer.pending()).extracting(ManualGameTimer.Task::at)
					.containsExactly(clock.instant().plusMillis(delay));
			timer.advance(Duration.ofMillis(delay));
		}
		assertThat(calls).containsOnlyOnce("6:tick:1:1", "8:tick:1:1").contains("6:tick:1:2");
		assertThat(sent("ROOM_CLOSED")).isEmpty();
	}

	@Test
	@DisplayName("배속을 변경해도 실패한 주차의 재시도 시각과 횟수를 유지한다")
	void changingSpeedPreservesRetryDeadlines() {
		var ledger = new RecordingPhaseListener.Ledger(calls) {
			@Override
			public void onPlaybackTick(com.if1997.contract.room.RoomContext room, int turn, int week) {
				if (week == 1 && calls.stream().filter("retry"::equals).count() < 3) {
					calls.add("retry");
					throw new IllegalStateException("retry");
				}
				super.onPlaybackTick(room, turn, week);
			}
		};
		var loop = new GameLoopService(roomRegistry, roomService, gameRegistry, broadcaster,
				java.util.List.of(new RecordingPhaseListener.Market(calls), ledger), timer, clock, PROPERTIES);
		String id = loop.start(guest("0"), singleRoom().roomId());
		loop.ready(guest("0"), id, "ready", 1, true);
		timer.advance(PLAYBACK.dividedBy(52));
		for (int delay : new int[] { 100, 200, 400 }) {
			var due = clock.instant().plusMillis(delay);
			loop.changeSpeed(guest("0"), id, "change-" + delay, delay == 200 ? 1 : 2);
			assertThat(timer.pending()).extracting(ManualGameTimer.Task::at).containsExactly(due);
			timer.advance(Duration.ofMillis(delay));
		}
		assertThat(calls).containsOnlyOnce("6:tick:1:1", "8:tick:1:1");
		assertThat(state(id).speed()).isEqualTo(2);
	}

	@Test
	@DisplayName("주차 처리 재시도를 모두 소진하면 다음 주로 넘어가지 않고 방을 닫는다")
	void repeatedFailureClosesRoomInsteadOfSkippingAWeek() {
		var ledger = new RecordingPhaseListener.Ledger(calls) {
			@Override
			public void onPlaybackTick(com.if1997.contract.room.RoomContext room, int turn, int week) {
				calls.add("attempt");
				throw new IllegalStateException("persistent failure");
			}
		};
		var loop = new GameLoopService(roomRegistry, roomService, gameRegistry, broadcaster,
				java.util.List.of(new RecordingPhaseListener.Market(calls), ledger), timer, clock, PROPERTIES);
		closeListeners.set(0, loop);
		var room = singleRoom();
		String id = loop.start(guest("0"), room.roomId());
		loop.ready(guest("0"), id, "ready", 1, true);
		timer.advance(PLAYBACK);
		assertThat(calls.stream().filter("attempt"::equals).count()).isEqualTo(4);
		assertThat(calls).doesNotContain("6:tick:1:2");
		assertThat(gameRegistry.findById(id)).isEmpty();
		assertThat(sent("ROOM_CLOSED")).hasSize(1);
		assertThat(timer.pending()).isEmpty();
	}

	@Test
	@DisplayName("배속 요청 한도에 도달해도 기존 요청 ID를 중복으로 식별한다")
	void boundedRequestIdsPreservePreviouslySeenIds() {
		var loop = new GameLoopState("speed-test");
		for (int i = 0; i < GameLoopState.MAX_SPEED_REQUESTS; i++) {
			assertThat(loop.firstSpeedRequest("change-" + i)).isTrue();
		}
		assertThat(loop.firstSpeedRequest("change-0")).isFalse();
		assertThatThrownBy(() -> loop.firstSpeedRequest("one-more"))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.SPEED_LIMIT));
	}

	@Test
	@DisplayName("배속을 여러 번 바꿔도 진행률을 유지하고 52주를 순서대로 한 번씩 공개한다")
	void preservesProgressAndDoesNotRepeatWeeks() {
		String id = startSolo();
		assertThat(state(id).phase()).isEqualTo(Phase.TRADING);
		service.changeSpeed(guest("0"), id, "first", 2);
		service.changeSpeed(guest("0"), id, "trade", 1);
		service.changeSpeed(guest("0"), id, "first", 2);
		assertThat(state(id).speed()).isOne();
		assertThat(state(id).phaseEndsAt()).isNull();
		assertThat(timer.pending()).isEmpty();
		ready(id, 0, "ready", true);
		timer.advance(Duration.ofMillis(6250));
		assertThat(state(id).nextWeek()).isEqualTo(14);
		var old = timer.takeNext();
		service.changeSpeed(guest("0"), id, "fast", 2);
		old.run();
		assertThat(state(id).nextWeek()).isEqualTo(14);
		var staleFast = timer.takeNext();
		service.changeSpeed(guest("0"), id, "slow", 1);
		staleFast.run();
		assertThat(state(id).nextWeek()).isEqualTo(14);
		service.changeSpeed(guest("0"), id, "again", 2);
		var snapshot = (GameLoopSnapshot) service.snapshotFor(roomOf(id).roomId(), 0);
		assertThat(snapshot.speed()).isEqualTo(2);
		assertThat(snapshot.phaseEndsAt()).isEqualTo(NOW.plusMillis(15625).toEpochMilli());
		timer.advance(Duration.ofMillis(9375));
		assertThat(calls.stream().filter(c -> c.startsWith("6:tick:1:")).toList())
				.isEqualTo(IntStream.rangeClosed(1, 52).mapToObj(w -> "6:tick:1:" + w).toList());
		assertThat(state(id).turn()).isEqualTo(2);
		assertThat(state(id).phase()).isEqualTo(Phase.TRADING);
		assertThat(state(id).phaseEndsAt()).isNull();
		assertThat(sent(GameEvents.SPEED_CHANGED)).hasSize(5);
	}

	@Test
	@DisplayName("2배속에서도 매매는 사용자가 종료할 때까지 기다린다")
	void tradingWaitsForInputEvenAtDoubleSpeed() {
		String id = startSolo();
		service.changeSpeed(guest("0"), id, "double", 2);
		timer.advance(Duration.ofHours(1));
		assertThat(state(id).phase()).isEqualTo(Phase.TRADING);
		ready(id, 0, "order", true);
		assertThat(state(id).phaseEndsAt()).isEqualTo(clock.instant().plusMillis(12500));
	}

	@Test
	@DisplayName("함께 하기, 허용하지 않는 배속, 비참가자의 배속 변경 요청을 거절한다")
	void rejectsMultiAndInvalidSpeedAndNonParticipant() {
		String id = startSolo();
		assertThatThrownBy(() -> service.changeSpeed(guest("0"), id, "bad", 3))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.INVALID_REQUEST));
		assertThatThrownBy(() -> service.changeSpeed(guest("1"), id, "other", 2))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_IN_GAME));
		var multi = new GameLoopFixture();
		String other = multi.startMulti(2);
		assertThatThrownBy(() -> multi.service.changeSpeed(GameLoopFixture.host(), other, "multi", 2))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.INVALID_REQUEST));
	}

	@Test
	@DisplayName("시장 초기화 실패 시 시작 이벤트와 예약 없이 함께 하기 대기실을 유지한다")
	void rejectsStartWhenMarketGenerationFails() {
		var market = new com.if1997.domain.market.service.MarketPhaseListener((seed, count) -> {
			throw new IllegalStateException("시장 생성 실패");
		}, null, broadcaster, new ScenarioConfig(), new SimpleMeterRegistry());
		var loop = new GameLoopService(roomRegistry, roomService, gameRegistry, broadcaster,
				List.of(market, new RecordingPhaseListener.Ledger(calls)), timer, clock, PROPERTIES);
		var room = multiRoom(2);

		assertThatThrownBy(() -> loop.start(host(), room.roomId())).isInstanceOfSatisfying(ApiException.class,
				e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.GAME_START_FAILED));
		timer.advance(Duration.ofMinutes(1));
		assertThat(room.status()).isEqualTo(RoomStatus.LOBBY);
		assertThat(gameRegistry.gameIdOfRoom(room.roomId())).isEmpty();
		assertThat(market.snapshotFor(room.roomId(), 0)).isNull();
		assertThat(sent("GAME_STARTED")).isEmpty();
		assertThat(sent("ROOM_CLOSED")).isEmpty();
		assertThat(calls).isEmpty();
	}

	@Test
	@DisplayName("장부 초기화 실패 시 역순으로 정리하고 같은 방에서 다시 시작한다")
	void rollsBackPartialInitializationAndAllowsRestart() {
		var market = new RecordingPhaseListener.Market(calls) {
			@Override
			public void onGameStartFailed(RoomContext room) {
				calls.add("market cleanup");
			}
		};
		var ledger = new RecordingPhaseListener.Ledger(calls) {
			private boolean first = true;

			@Override
			public void onGameStart(RoomContext room, String gameId) {
				super.onGameStart(room, gameId);
				if (first) {
					first = false;
					throw new IllegalStateException("장부 초기화 실패");
				}
			}

			@Override
			public void onGameStartFailed(RoomContext room) {
				calls.add("ledger cleanup");
			}
		};
		var loop = new GameLoopService(roomRegistry, roomService, gameRegistry, broadcaster,
				List.of(market, ledger, new RecordingPhaseListener.ResultStore(calls)), timer, clock, PROPERTIES);
		var room = singleRoom();
		assertThatThrownBy(() -> loop.start(guest("0"), room.roomId())).isInstanceOf(ApiException.class);
		assertThat(calls).containsExactly("6:start", "8:start", "ledger cleanup", "market cleanup");
		assertThat(room.status()).isEqualTo(RoomStatus.LOBBY);
		String id = loop.start(guest("0"), room.roomId());
		assertThat(gameRegistry.gameIdOfRoom(room.roomId())).contains(id);
		assertThat(sent("GAME_STARTED")).hasSize(1);
		assertThat(state(id).phase()).isEqualTo(Phase.TRADING);
	}
}
