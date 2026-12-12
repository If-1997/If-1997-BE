package com.if1997.room.dto;

/** ROOM_CLOSED의 payload. 방이 왜 정리됐는지 알려 준다. */
public record RoomClosedPayload(Reason reason) {

	public enum Reason {
		/** 혼자 하기에서 마지막 입력 뒤 30분이 지나 정리됨 (F3-4). */
		IDLE
	}

	public static RoomClosedPayload idle() {
		return new RoomClosedPayload(Reason.IDLE);
	}
}
