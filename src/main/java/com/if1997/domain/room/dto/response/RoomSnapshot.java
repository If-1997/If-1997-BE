package com.if1997.domain.room.dto.response;

import java.util.List;

import com.if1997.contract.model.GameMode;
import com.if1997.domain.room.service.RoomStatus;

/**
 * GET /games/{gameId}/state의 room 키이자, 로비 새로고침(#67) GET /rooms/{roomId}의 응답이다.
 * 참가자(seat, nickname, connected, guest)와 hostSeat, status, mode, inviteCode(혼자 하기면 null).
 */
public record RoomSnapshot(List<Participant> participants, int hostSeat, RoomStatus status,
		GameMode mode, String inviteCode, int maxPlayers) {

	/** connected는 {@link com.if1997.contract.model.Seat#connected}를 그대로 읽는다 — 세션이 끊기고
	 * 다시 붙는 것을 반영하는 건 {@link com.if1997.domain.room.service.RoomPresenceListener}(#64)의 몫이다. */
	public record Participant(int seat, String nickname, boolean connected, boolean guest, boolean ready, String readyRequestId) {
	}
}
