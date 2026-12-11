package com.if1997.room.dto;

import com.if1997.room.JoinResult;

public record JoinRoomResponse(String roomId, int seat) {

	public static JoinRoomResponse from(JoinResult result) {
		return new JoinRoomResponse(result.roomId(), result.seat());
	}
}
