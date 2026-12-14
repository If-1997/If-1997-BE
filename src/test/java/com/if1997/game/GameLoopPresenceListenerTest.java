package com.if1997.game;

import static com.if1997.game.GameLoopFixture.NEWS;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.if1997.contract.model.Phase;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.Seat;
import com.if1997.room.Room;

/** GameLoopPresenceListener는 GameLoopService.reevaluateReadiness로 그대로 전달하기만 한다 (F12-2). */
class GameLoopPresenceListenerTest {

	private final GameLoopFixture f = new GameLoopFixture();
	private final GameLoopPresenceListener listener = new GameLoopPresenceListener(f.service);

	@Test
	@DisplayName("onDisconnected는 GameLoopService.reevaluateReadiness를 그대로 부른다")
	void onDisconnectedDelegatesToReevaluateReadiness() {
		String gameId = f.startMulti(2);
		f.timer.advance(NEWS);
		f.ready(gameId, 0, "req-0", true);
		Room room = f.roomOf(gameId);
		Principal seat1 = GameLoopFixture.guest("1");
		Seat seat = room.seatOf(seat1).orElseThrow();
		room.withLock(() -> {
			seat.markConnected(false);
			return null;
		});

		listener.onDisconnected(seat1);

		assertThat(f.state(gameId).phase()).isEqualTo(Phase.PLAYBACK);
	}

	@Test
	@DisplayName("onConnected도 GameLoopService.reevaluateReadiness를 그대로 부른다")
	void onConnectedDelegatesToReevaluateReadinessToo() {
		listener.onConnected(GameLoopFixture.guest("nobody"));
	}
}
