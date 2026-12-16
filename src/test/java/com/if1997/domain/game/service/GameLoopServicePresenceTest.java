package com.if1997.domain.game.service;

import static com.if1997.domain.game.service.GameLoopFixture.NEWS;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.if1997.contract.model.Phase;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.Seat;
import com.if1997.domain.room.service.Room;

/** GameLoopService.reevaluateReadiness가 끊김·재접속에 반응하는지 (F12-2). 실제로는
 * GameLoopPresenceListener가 SessionPresenceListener로서 이 메서드를 그대로 호출해 전달한다. */
class GameLoopServicePresenceTest {

	private final GameLoopFixture f = new GameLoopFixture();

	private void disconnect(Room room, Principal principal) {
		Seat seat = room.seatOf(principal).orElseThrow();
		room.withLock(() -> {
			seat.markConnected(false);
			return null;
		});
		f.service.reevaluateReadiness(principal, room.roomId());
	}

	@Test
	@DisplayName("접속 중인 사람이 이미 모두 준비했는데 한 명이 더 끊기면 바로 지켜보기로 넘어간다")
	void disconnectAdvancesToPlaybackWhenRemainingConnectedSeatsAreAllReady() {
		String gameId = f.startMulti(2);
		f.timer.advance(NEWS);
		f.ready(gameId, 0, "req-0", true);
		Room room = f.roomOf(gameId);

		disconnect(room, GameLoopFixture.guest("1"));

		assertThat(f.state(gameId).phase()).isEqualTo(Phase.PLAYBACK);
	}

	@Test
	@DisplayName("끊긴 사람이 아직 준비 안 한 사람이면 그대로 사고팔기에 머문다")
	void disconnectDoesNotAdvanceWhenTheRemainingConnectedSeatIsNotReady() {
		String gameId = f.startMulti(2);
		f.timer.advance(NEWS);
		Room room = f.roomOf(gameId);

		disconnect(room, GameLoopFixture.guest("1"));

		assertThat(f.state(gameId).phase()).isEqualTo(Phase.TRADING);
	}

	@Test
	@DisplayName("사고팔기가 아닌 단계에서는 끊겨도 단계를 바꾸지 않는다")
	void disconnectDoesNothingOutsideTradingPhase() {
		String gameId = f.startMulti(2);
		Room room = f.roomOf(gameId);

		disconnect(room, GameLoopFixture.guest("1"));

		assertThat(f.state(gameId).phase()).isEqualTo(Phase.NEWS);
	}

	@Test
	@DisplayName("다시 연결돼도 같은 판단을 다시 한다")
	void connectReevaluatesReadinessToo() {
		String gameId = f.startMulti(2);
		f.timer.advance(NEWS);
		f.ready(gameId, 0, "req-0", true);
		Room room = f.roomOf(gameId);
		Principal seat1 = GameLoopFixture.guest("1");
		disconnect(room, seat1);
		assertThat(f.state(gameId).phase()).isEqualTo(Phase.PLAYBACK);

		// 이미 PLAYBACK으로 넘어간 뒤라 다시 연결돼도 TRADING으로 되돌아가지는 않는다.
		room.withLock(() -> {
			room.seatOf(seat1).orElseThrow().markConnected(true);
			return null;
		});
		f.service.reevaluateReadiness(seat1, room.roomId());

		assertThat(f.state(gameId).phase()).isEqualTo(Phase.PLAYBACK);
	}

	@Test
	@DisplayName("어느 방에도 없는 사람이 끊겨도 예외 없이 조용히 무시한다")
	void ignoresSilentlyWhenPersonHasNoGame() {
		f.service.reevaluateReadiness(GameLoopFixture.guest("nobody"), "missing");
	}
}
