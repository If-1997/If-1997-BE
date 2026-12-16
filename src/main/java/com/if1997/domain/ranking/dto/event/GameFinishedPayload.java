package com.if1997.domain.ranking.dto.event;

/** GAME_FINISHED { gameId }. 자세한 결과는 GET /api/games/{gameId}/result로 받는다. */
public record GameFinishedPayload(String gameId) {
}
