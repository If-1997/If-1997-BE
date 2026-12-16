package com.if1997.domain.room.dto.event;

import com.if1997.contract.model.Seat;

/** PLAYER_CONNECTION의 payload. */
public record PlayerConnectionPayload(int seat, boolean connected) {

	public static PlayerConnectionPayload from(Seat seat) {
		return new PlayerConnectionPayload(seat.seat(), seat.connected());
	}
}
