package com.if1997.domain.room.dto.response;

/** inviteCode는 혼자 하기 방이면 null이다. */
public record CreateRoomResponse(String roomId, String inviteCode) {
}
