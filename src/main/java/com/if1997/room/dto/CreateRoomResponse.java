package com.if1997.room.dto;

import com.if1997.room.Room;

/** inviteCode는 혼자 하기 방이면 null이다. */
public record CreateRoomResponse(String roomId, String inviteCode) {

	public static CreateRoomResponse from(Room room) {
		return new CreateRoomResponse(room.roomId(), room.inviteCode());
	}
}
