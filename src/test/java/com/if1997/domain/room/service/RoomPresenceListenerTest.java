package com.if1997.domain.room.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.fake.RecordingRoomBroadcaster;
import com.if1997.contract.fake.RecordingRoomBroadcaster.Sent;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.contract.model.Seat;
import com.if1997.domain.room.dto.event.PlayerConnectionPayload;

class RoomPresenceListenerTest {

	private final RoomRegistry roomRegistry = new RoomRegistry();
	private final RecordingRoomBroadcaster broadcaster = new RecordingRoomBroadcaster();
	private final RoomPresenceListener listener = new RoomPresenceListener(roomRegistry, broadcaster, new SimpleMeterRegistry());

	private static Principal guest(String id) {
		return new Principal(PrincipalType.GUEST, id, "손님" + id);
	}

	private Room roomWith(Principal... members) {
		Room room = Room.create("room-1", "ABC234", GameMode.MULTI, members[0], Instant.EPOCH, 4);
		for (int i = 1; i < members.length; i++) {
			Principal member = members[i];
			room.withLock(() -> room.addSeat(member, Instant.EPOCH));
		}
		room.withLock(() -> {
			room.seats().forEach(s -> s.markConnected(true));
			return null;
		});
		roomRegistry.save(room);
		roomRegistry.assignMember(members[0].identityKey(), GameMode.MULTI, room.roomId());
		for (int i = 1; i < members.length; i++) {
			roomRegistry.assignMember(members[i].identityKey(), GameMode.MULTI, room.roomId());
		}
		return room;
	}

	private Seat seatOf(Room room, Principal principal) {
		return room.seatOf(principal).orElseThrow();
	}

	@Test
	@DisplayName("끊기면 그 자리가 connected=false가 되고 PLAYER_CONNECTION이 간다")
	void onDisconnectedMarksSeatDisconnectedAndBroadcasts() {
		Principal host = guest("host");
		Room room = roomWith(host);

		listener.onDisconnected(host, "room-1");

		assertThat(seatOf(room, host).connected()).isFalse();
		assertThat(broadcaster.sent()).containsExactly(
				new Sent(room.roomId(), null, RoomEvents.PLAYER_CONNECTION, new PlayerConnectionPayload(0, false)));
	}

	@Test
	@DisplayName("다시 연결되면 connected=true로 돌아오고 PLAYER_CONNECTION이 다시 간다")
	void onConnectedMarksSeatConnectedAndBroadcastsAgain() {
		Principal host = guest("host");
		Room room = roomWith(host);
		listener.onDisconnected(host, "room-1");

		listener.onConnected(host, "room-1");

		assertThat(seatOf(room, host).connected()).isTrue();
		assertThat(broadcaster.sent()).extracting(Sent::payload).containsExactly(
				new PlayerConnectionPayload(0, false), new PlayerConnectionPayload(0, true));
	}

	@Test
	@DisplayName("이미 연결 상태면 다시 알리지 않는다")
	void onConnectedDoesNotRebroadcastWhenAlreadyConnected() {
		Principal host = guest("host");
		roomWith(host);

		listener.onConnected(host, "room-1");

		assertThat(broadcaster.sent()).isEmpty();
	}

	@Test
	@DisplayName("이미 끊긴 상태면 다시 알리지 않는다")
	void onDisconnectedDoesNotRebroadcastWhenAlreadyDisconnected() {
		Principal host = guest("host");
		roomWith(host);
		listener.onDisconnected(host, "room-1");

		listener.onDisconnected(host, "room-1");

		assertThat(broadcaster.sent()).hasSize(1);
	}

	@Test
	@DisplayName("어느 방에도 없는 사람이면 조용히 무시한다")
	void ignoresSilentlyWhenPersonHasNoRoom() {
		listener.onDisconnected(guest("nobody"), "room-1");

		assertThat(broadcaster.sent()).isEmpty();
	}

	@Test
	@DisplayName("이미 닫힌 방이면 무시한다")
	void ignoresSilentlyWhenRoomIsClosed() {
		Principal host = guest("host");
		Room room = roomWith(host);
		room.withLock(() -> {
			room.close();
			return null;
		});

		listener.onDisconnected(host, "room-1");

		assertThat(seatOf(room, host).connected()).isTrue();
		assertThat(broadcaster.sent()).isEmpty();
	}

	@Test
	@DisplayName("이미 닫힌 방이면 재접속해도 무시한다")
	void ignoresSilentlyOnConnectedWhenRoomIsClosed() {
		Principal host = guest("host");
		Room room = roomWith(host);
		listener.onDisconnected(host, "room-1");
		room.withLock(() -> {
			room.close();
			return null;
		});

		listener.onConnected(host, "room-1");

		assertThat(seatOf(room, host).connected()).isFalse();
		assertThat(broadcaster.sent()).hasSize(1);
	}

	@Test
	@DisplayName("자리가 여럿이어도 그 사람 자리만 바뀐다")
	void onlyTargetSeatIsChangedInMultiSeatRoom() {
		Principal host = guest("host");
		Principal guestPlayer = guest("guest");
		Room room = roomWith(host, guestPlayer);

		listener.onDisconnected(guestPlayer, "room-1");

		assertThat(seatOf(room, guestPlayer).connected()).isFalse();
		assertThat(seatOf(room, host).connected()).isTrue();
		assertThat(broadcaster.sent()).containsExactly(
				new Sent(room.roomId(), null, RoomEvents.PLAYER_CONNECTION, new PlayerConnectionPayload(1, false)));
	}
}
