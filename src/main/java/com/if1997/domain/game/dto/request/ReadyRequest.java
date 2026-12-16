package com.if1997.domain.game.dto.request;

/**
 * POST /games/{gameId}/ready의 body.
 * requestId: 같은 요청을 다시 보내도 한 번만 반영하기 위한 클라이언트 요청 ID (S8).
 * turn: 이 준비 완료가 어느 턴의 사고팔기에 대한 것인지. 늦게 도착한 지난 턴의 요청을 거절하는 데 쓴다.
 */
public record ReadyRequest(String requestId, Integer turn, Boolean ready) {
}
