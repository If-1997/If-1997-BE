package com.if1997.domain.room.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.room.dto.response.RoomSnapshot;

class RoomSnapshotPartTest {

	private final RoomRegistry roomRegistry = new RoomRegistry();
	private final RoomSnapshotPart snapshotPart = new RoomSnapshotPart(roomRegistry);

	@Test
	@DisplayName("참가자·방장·상태를 그대로 담는다")
	void snapshotIncludesParticipantsHostAndStatus() {
		Principal host = new Principal(PrincipalType.GUEST, "host", "손님1");
		Principal guest = new Principal(PrincipalType.GUEST, "guest", "손님2");
		Room room = Room.create("room-1", "ABC123", GameMode.MULTI, host, Instant.now(), 4);
		room.withLock(() -> room.addSeat(guest, Instant.now()));
		roomRegistry.save(room);

		RoomSnapshot snapshot = (RoomSnapshot) snapshotPart.snapshotFor("room-1", 0);

		assertThat(snapshot.hostSeat()).isEqualTo(0);
		assertThat(snapshot.status()).isEqualTo(RoomStatus.LOBBY);
		assertThat(snapshot.participants()).extracting(RoomSnapshot.Participant::seat).containsExactly(0, 1);
		assertThat(snapshot.participants()).extracting(RoomSnapshot.Participant::nickname)
				.containsExactly("손님1", "손님2");
		assertThat(snapshot.participants()).noneMatch(RoomSnapshot.Participant::connected);
		assertThat(snapshot.participants().getFirst().readyRequestId()).isNotBlank();
		assertThat(snapshot.participants().getLast().readyRequestId()).isNull();
	}

	@Test
	@DisplayName("혼자 하기는 대기실 준비 요청 ID를 발급하지 않는다")
	void snapshotIsSameForEverySeat() {
		Principal host = new Principal(PrincipalType.GUEST, "host", "손님1");
		Room room = Room.create("room-2", null, GameMode.SINGLE, host, Instant.now(), 1);
		roomRegistry.save(room);

		Object forHostSeat = snapshotPart.snapshotFor("room-2", 0);
		Object forOtherSeat = snapshotPart.snapshotFor("room-2", 1);

		assertThat(forHostSeat).isEqualTo(forOtherSeat);
	}

	@Test
	@DisplayName("모르는 방이면 null을 돌려준다")
	void snapshotForUnknownRoomIsNull() {
		Object snapshot = snapshotPart.snapshotFor("missing-room", 0);

		assertThat(snapshot).isNull();
	}

	@Test
	@DisplayName("key는 room이다")
	void keyIsRoom() {
		assertThat(snapshotPart.key()).isEqualTo("room");
	}

	@Test
	@DisplayName("같이 하기 방은 mode와 초대 코드를 그대로 담는다")
	void snapshotIncludesModeAndInviteCodeForMultiRoom() {
		Principal host = new Principal(PrincipalType.GUEST, "host", "손님1");
		Room room = Room.create("room-3", "ABC123", GameMode.MULTI, host, Instant.now(), 4);
		roomRegistry.save(room);

		RoomSnapshot snapshot = (RoomSnapshot) snapshotPart.snapshotFor("room-3", 0);

		assertThat(snapshot.mode()).isEqualTo(GameMode.MULTI);
		assertThat(snapshot.inviteCode()).isEqualTo("ABC123");
	}

	@Test
	@DisplayName("혼자 하기 방은 초대 코드가 null이다")
	void snapshotHasNullInviteCodeForSingleRoom() {
		Principal host = new Principal(PrincipalType.GUEST, "host", "손님1");
		Room room = Room.create("room-4", null, GameMode.SINGLE, host, Instant.now(), 1);
		roomRegistry.save(room);

		RoomSnapshot snapshot = (RoomSnapshot) snapshotPart.snapshotFor("room-4", 0);

		assertThat(snapshot.mode()).isEqualTo(GameMode.SINGLE);
		assertThat(snapshot.inviteCode()).isNull();
	}
}
