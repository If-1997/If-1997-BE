package com.if1997.domain.room.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;

class RoomRegistryTest {

	private final RoomRegistry registry = new RoomRegistry();

	private static Room room(String roomId, String inviteCode, GameMode mode) {
		return Room.create(roomId, inviteCode, mode, new Principal(PrincipalType.GUEST, "a", "손님"), Instant.EPOCH, mode == GameMode.SINGLE ? 1 : 4);
	}

	private void saveWithCode(Room room) {
		registry.save(room);
		if (room.inviteCode() != null) {
			registry.reserveInviteCode(room.inviteCode(), room.roomId());
		}
	}

	@Test
	void 지운_방은_roomId와_초대_코드로_찾을_수_없고_코드는_다른_방이_다시_쓸_수_있다() {
		Room room = room("room-1", "ABC234", GameMode.MULTI);
		saveWithCode(room);

		registry.remove(room);

		assertThat(registry.findById("room-1")).isEmpty();
		assertThat(registry.findByInviteCode("ABC234")).isEmpty();
		assertThat(registry.reserveInviteCode("ABC234", "room-2")).isTrue();
	}

	@Test
	void 초대_코드가_없는_혼자_하기_방도_지울_수_있다() {
		Room room = room("room-1", null, GameMode.SINGLE);
		saveWithCode(room);

		registry.remove(room);

		assertThat(registry.findById("room-1")).isEmpty();
	}

	@Test
	void 같은_id라도_다른_방_객체로는_지워지지_않는다() {
		Room saved = room("room-1", "ABC234", GameMode.MULTI);
		saveWithCode(saved);

		registry.remove(room("room-1", "ABC234", GameMode.MULTI));

		assertThat(registry.findById("room-1")).containsSame(saved);
		assertThat(registry.findByInviteCode("ABC234")).containsSame(saved);
	}

	@Test
	void findAll은_복사본이라_뒤의_변경이_반영되지_않는다() {
		Room first = room("room-1", null, GameMode.SINGLE);
		registry.save(first);

		var snapshot = registry.findAll();
		registry.save(room("room-2", null, GameMode.SINGLE));

		assertThat(snapshot).containsExactly(first);
		assertThat(registry.findAll()).hasSize(2);
	}

	@Test
	@DisplayName("배정된 사람은 roomIdOfMember로 그 방을 찾는다")
	void roomIdOfMemberReturnsTheAssignedRoom() {
		registry.assignMember("member-1", GameMode.MULTI, "room-1");

		assertThat(registry.roomIdOfMember("member-1")).contains("room-1");
	}

	@Test
	@DisplayName("배정된 적 없는 사람은 roomIdOfMember가 비어 있다")
	void roomIdOfMemberIsEmptyForAnUnassignedMember() {
		assertThat(registry.roomIdOfMember("nobody")).isEmpty();
	}

	@Test
	@DisplayName("배정이 풀리면 roomIdOfMember도 더는 그 방을 찾지 못한다")
	void roomIdOfMemberIsEmptyAfterRelease() {
		registry.assignMember("member-1", GameMode.MULTI, "room-1");

		registry.releaseMember("member-1", GameMode.MULTI, "room-1");

		assertThat(registry.roomIdOfMember("member-1")).isEmpty();
	}
}
