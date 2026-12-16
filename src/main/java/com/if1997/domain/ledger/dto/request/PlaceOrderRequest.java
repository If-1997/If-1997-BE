package com.if1997.domain.ledger.dto.request;

import com.if1997.contract.model.Side;

/** POST /games/{gameId}/orders의 body (PRD "주문"). quantity는 금액·수량은 long이어야 한다는 규칙을 따른다. */
public record PlaceOrderRequest(String clientOrderId, String companyCode, Side side, Long quantity) {
}
