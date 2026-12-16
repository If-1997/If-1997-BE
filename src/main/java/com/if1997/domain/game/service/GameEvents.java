package com.if1997.domain.game.service;

/** 모듈 4가 RoomBroadcaster로 보내는 이벤트 이름 (PRD "연결과 진행" API 표). */
public final class GameEvents {

	public static final String GAME_STARTED = "GAME_STARTED";
	public static final String PHASE_CHANGED = "PHASE_CHANGED";
	public static final String READY_UPDATED = "READY_UPDATED";

	public static final String SPEED_CHANGED = "SPEED_CHANGED";

	private GameEvents() {
	}
}
