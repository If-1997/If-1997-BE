package com.if1997.domain.game.service;

import static com.if1997.domain.game.service.GameLoopFixture.NEWS;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.if1997.contract.model.Phase;
import com.if1997.domain.game.dto.response.GameLoopSnapshot;
import com.if1997.domain.room.service.Room;

class GameLoopServiceSnapshotTest {

	private final GameLoopFixture f = new GameLoopFixture();

	@Test
	@DisplayName("key는 loop이다")
	void keyIsLoop() {
		assertThat(f.service.key()).isEqualTo("loop");
	}

	@Test
	@DisplayName("turn·phase·readySeats를 지금 상태 그대로 담는다")
	void snapshotReflectsCurrentTurnPhaseAndReadySeats() {
		String gameId = f.startMulti(2);
		f.timer.advance(NEWS);
		f.ready(gameId, 0, "req-1", true);
		Room room = f.roomOf(gameId);

		GameLoopSnapshot snapshot = (GameLoopSnapshot) f.service.snapshotFor(room.roomId(), 0);

		assertThat(snapshot.turn()).isEqualTo(1);
		assertThat(snapshot.phase()).isEqualTo(Phase.TRADING);
		assertThat(snapshot.readySeats()).containsExactly(0);
		assertThat(snapshot.phaseEndsAt()).isNotNull();
	}

	@Test
	@DisplayName("혼자 하기의 사고팔기는 phaseEndsAt이 null이다")
	void soloTradingHasNoPhaseEndsAt() {
		Room room = f.singleRoom();
		String gameId = f.service.start(GameLoopFixture.guest("0"), room.roomId());
		f.timer.advance(NEWS);

		GameLoopSnapshot snapshot = (GameLoopSnapshot) f.service.snapshotFor(room.roomId(), 0);

		assertThat(snapshot.phase()).isEqualTo(Phase.TRADING);
		assertThat(snapshot.phaseEndsAt()).isNull();
	}

	@Test
	@DisplayName("진행 중인 게임이 없는 방이면 null을 돌려준다")
	void snapshotForRoomWithoutGameIsNull() {
		assertThat(f.service.snapshotFor("missing-room", 0)).isNull();
	}
}
