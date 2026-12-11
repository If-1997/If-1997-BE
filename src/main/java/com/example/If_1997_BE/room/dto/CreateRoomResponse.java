package com.example.If_1997_BE.room.dto;

import com.example.If_1997_BE.room.Room;

/** inviteCode는 혼자 하기 방이면 null이다. */
public record CreateRoomResponse(String roomId, String inviteCode) {

	public static CreateRoomResponse from(Room room) {
		return new CreateRoomResponse(room.roomId(), room.inviteCode());
	}
}
