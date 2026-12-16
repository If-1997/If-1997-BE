package com.if1997.gateway.dto.event;

/**
 * 클라이언트로 가는 모든 이벤트의 봉투 (PRD "WebSocket 프로토콜").
 * seq는 방 전체 이벤트에서는 방마다, 개인 이벤트에서는 (방, 자리)마다 따로 1씩 늘어난다.
 */
public record EventEnvelope(String type, String roomId, long seq, long serverTime, Object payload) {
}
