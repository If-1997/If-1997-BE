package com.if1997.domain.room.dto.response;

import com.if1997.domain.room.service.JoinResult;

public record JoinRoomResponse(String roomId, int seat) {

	public static JoinRoomResponse from(JoinResult result) {
		return new JoinRoomResponse(result.roomId(), result.seat());
	}
}
