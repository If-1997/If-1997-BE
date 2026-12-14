package com.if1997.room.dto;

import java.util.List;

import com.if1997.room.RoomStatus;

/** GET /games/{gameId}/state의 room 키. 참가자(seat, nickname, connected)와 hostSeat, status. */
public record RoomSnapshot(List<Participant> participants, int hostSeat, RoomStatus status) {

	public record Participant(int seat, String nickname, boolean connected) {
	}
}
