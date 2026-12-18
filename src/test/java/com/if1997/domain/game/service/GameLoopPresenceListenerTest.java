package com.if1997.domain.game.service;

import static com.if1997.domain.game.service.GameLoopFixture.NEWS;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.model.Phase;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.Seat;
import com.if1997.domain.room.service.Room;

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

		listener.onDisconnected(seat1, room.roomId());

		assertThat(f.state(gameId).phase()).isEqualTo(Phase.PLAYBACK);
	}

	@Test
	@DisplayName("onConnected도 GameLoopService.reevaluateReadiness를 그대로 부른다")
	void onConnectedDelegatesToReevaluateReadinessToo() {
		String gameId = f.startMulti(2);
		f.timer.advance(NEWS);
		f.ready(gameId, 0, "req-0", true);
		// ready()를 거치지 않고 상태를 직접 바꿔서, 이 테스트가 끝나기 전까지는 아무도 재판단하지
		// 않은 "대기 중" 조건을 만든다 — ready()로 넣으면 그 안에서 바로 재판단해버려 구분이 안 된다.
		f.state(gameId).setReady(1, true);
		assertThat(f.state(gameId).phase()).isEqualTo(Phase.TRADING);

		listener.onConnected(GameLoopFixture.guest("1"), f.roomOf(gameId).roomId());

		assertThat(f.state(gameId).phase()).isEqualTo(Phase.PLAYBACK);
	}

	@Test
	void 혼자_하기_접속은_함께_하기의_준비_상태를_재판단하지_않는다() {
		var guest = GameLoopFixture.guest("1");
		var gameId = f.startMulti(2);
		var solo = f.roomService.createRoom(guest, com.if1997.contract.model.GameMode.SINGLE);
		f.timer.advance(NEWS);
		f.ready(gameId, 0, "req-0", true);
		f.state(gameId).setReady(1, true);
		listener.onDisconnected(guest, solo.roomId());
		assertThat(f.state(gameId).phase()).isEqualTo(Phase.TRADING);
		listener.onDisconnected(guest, f.roomOf(gameId).roomId());
		assertThat(f.state(gameId).phase()).isEqualTo(Phase.PLAYBACK);
	}

	@Test
	void 혼자_하기_연결이_끊긴_사이_도착한_준비는_재접속하면_진행된다() {
		var solo = f.singleRoom();
		var player = GameLoopFixture.guest("0");
		var id = f.service.start(player, solo.roomId());
		var presence = new com.if1997.domain.room.service.RoomPresenceListener(f.roomRegistry, f.broadcaster,
				new SimpleMeterRegistry());
		presence.onDisconnected(player, solo.roomId());
		f.ready(id, 0, "late-ready", true);
		assertThat(f.state(id).phase()).isEqualTo(Phase.TRADING);
		presence.onConnected(player, solo.roomId());
		listener.onConnected(player, solo.roomId());
		assertThat(f.state(id).phase()).isEqualTo(Phase.PLAYBACK);
	}
}
