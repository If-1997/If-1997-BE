package com.if1997.domain.ranking.service;

/** 순위·결과(9)가 방 전체에 보내는 WebSocket 이벤트 타입 (PRD 모듈 9 API 표). */
final class RankingEvents {

	static final String RANKING_UPDATED = "RANKING_UPDATED";
	static final String GAME_FINISHED = "GAME_FINISHED";

	private RankingEvents() {
	}
}
