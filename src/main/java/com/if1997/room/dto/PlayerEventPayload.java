package com.if1997.room.dto;

import com.if1997.contract.model.Seat;

/** PLAYER_JOINED, PLAYER_LEFT의 payload. */
public record PlayerEventPayload(int seat, String nickname) {

	public static PlayerEventPayload from(Seat seat) {
		return new PlayerEventPayload(seat.seat(), seat.nickname());
	}
}
