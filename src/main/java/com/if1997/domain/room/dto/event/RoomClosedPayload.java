package com.if1997.domain.room.dto.event;

/** ROOM_CLOSED의 payload. 방이 왜 정리됐는지 알려 준다. */
public record RoomClosedPayload(Reason reason) {

	public enum Reason {
		/** 혼자 하기에서 마지막 입력 뒤 24시간이 지나 정리됨 (F3-4). */
		IDLE,
		/** 혼자 하기를 플레이어가 포기해 정리됨 (POST /rooms/{roomId}/abandon). */
		ABANDONED,
		PLAYBACK_FAILED
	}

	public static RoomClosedPayload idle() {
		return new RoomClosedPayload(Reason.IDLE);
	}

	public static RoomClosedPayload abandoned() {
		return new RoomClosedPayload(Reason.ABANDONED);
	}
}
