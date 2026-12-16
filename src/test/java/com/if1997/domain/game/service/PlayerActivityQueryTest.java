package com.if1997.domain.game.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.room.RoomAccess;

class PlayerActivityQueryTest {
	private final GameLoopFixture game = new GameLoopFixture();
	private final Principal host = GameLoopFixture.host();

	@Test
	@DisplayName("회원 배정만 남아 있어도 변경은 막고 존재하지 않는 방은 내 정보에서 제외한다")
	void distinguishesAssignmentFromLiveRoom() {
		var query = new PlayerActivityQuery(game.roomRegistry, game.gameRegistry);
		game.roomRegistry.assignMember(host.identityKey(), GameMode.MULTI, "missing");
		assertThat(query.hasAssignment(host)).isTrue();
		assertThat(query.current(host, GameMode.MULTI)).isEmpty();
	}

	@Test
	@DisplayName("방을 찾은 뒤 게임이 시작되면 잠금 안에서 새 게임 번호를 읽는다")
	void reportsStartDuringLookup() throws Exception {
		checkConcurrentLookup(true);
	}

	@Test
	@DisplayName("방을 찾은 뒤 방장이 나가면 이전 대기실을 반환하지 않는다")
	void ignoresClosedRoomDuringLookup() throws Exception {
		checkConcurrentLookup(false);
	}

	private void checkConcurrentLookup(boolean start) throws Exception {
		var room = game.multiRoom(start ? 2 : 1);
		var found = new CountDownLatch(1);
		RoomAccess access = new RoomAccess() {
			public java.util.Optional<RoomAccess.View> findById(String id) {
				found.countDown();
				return java.util.Optional.of(room);
			}

			public java.util.Optional<String> roomIdOfMember(String key, GameMode mode) {
				return game.roomRegistry.roomIdOfMember(key, mode);
			}
		};
		var query = new PlayerActivityQuery(access, game.gameRegistry);
		try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
			var future = room.withLock(() -> {
				var read = executor.submit(() -> query.current(host, GameMode.MULTI));
				try {
					assertThat(found.await(3, TimeUnit.SECONDS)).isTrue();
				} catch (InterruptedException ex) {
					throw new AssertionError(ex);
				}
				if (start) game.service.start(host, room.roomId());
				else game.roomService.leave(host, room.roomId());
				return read;
			});
			var activity = future.get(3, TimeUnit.SECONDS);
			if (start) {
				assertThat(activity.orElseThrow().gameId()).isEqualTo(game.gameRegistry.gameIdOfRoom(room.roomId()).orElseThrow());
			} else {
				assertThat(activity).isEmpty();
			}
		}
	}
}
