package com.if1997.domain.game.dto.event;

import java.util.List;

import com.if1997.contract.model.Seat;

/** GAME_STARTED의 payload. */
public record GameStartedPayload(String gameId, List<SeatSummary> seats) {

	public record SeatSummary(int seat, String nickname) {
	}

	public static GameStartedPayload of(String gameId, List<Seat> seats) {
		return new GameStartedPayload(gameId, seats.stream()
				.map(seat -> new SeatSummary(seat.seat(), seat.nickname()))
				.toList());
	}
}
