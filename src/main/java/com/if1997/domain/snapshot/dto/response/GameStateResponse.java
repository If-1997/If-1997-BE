package com.if1997.domain.snapshot.dto.response;

/** GET /games/{gameId}/state 응답. 각 필드는 해당 모듈에 아직 상태가 없으면 null일 수 있다. */
public record GameStateResponse(
		Object room, Object loop, Object market, Object ledger, Object ranking, Object chat,
		long seq, long serverTime) {
}
