package com.if1997.domain.ledger.dto.response;

import com.if1997.contract.model.Portfolio;

/** POST /games/{gameId}/orders의 응답 (PRD "주문" 예시: turn, price, fee, portfolio). */
public record OrderResponse(int turn, long price, long fee, Portfolio portfolio) {
}
