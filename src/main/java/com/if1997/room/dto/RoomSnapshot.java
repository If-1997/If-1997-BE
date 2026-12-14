package com.if1997.room.dto;

import java.util.List;

import com.if1997.contract.model.GameMode;
import com.if1997.room.RoomStatus;

/**
 * GET /games/{gameId}/state의 room 키이자, 로비 새로고침(#67) GET /rooms/{roomId}의 응답이다.
 * 참가자(seat, nickname, connected)와 hostSeat, status, mode, inviteCode(혼자 하기면 null).
 */
public record RoomSnapshot(List<Participant> participants, int hostSeat, RoomStatus status,
		GameMode mode, String inviteCode) {

	/** connected는 {@link com.if1997.contract.model.Seat#connected}를 그대로 읽는다 — 그 필드는
	 * 세터가 없어 항상 true다(끊김 추적 자체가 아직 없음, 이슈 #64 선행 필요). #64가 들어오면 이 값도
	 * 별도 변경 없이 바로 정확해진다. */
	public record Participant(int seat, String nickname, boolean connected) {
	}
}
