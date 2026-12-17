package com.if1997.domain.room.service;

/** 모듈 3이 RoomBroadcaster로 보내는 이벤트 이름 (PRD "연결과 진행" API 표). */
public final class RoomEvents {

	public static final String LOBBY_CHANGED = "LOBBY_CHANGED";
	public static final String PLAYER_JOINED = "PLAYER_JOINED";
	public static final String PLAYER_LEFT = "PLAYER_LEFT";
	public static final String HOST_CHANGED = "HOST_CHANGED";
	public static final String ROOM_CLOSED = "ROOM_CLOSED";
	public static final String PLAYER_CONNECTION = "PLAYER_CONNECTION";

	private RoomEvents() {
	}
}
