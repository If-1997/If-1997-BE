package com.if1997.ledger.dto;

import com.if1997.contract.model.Side;

/** POST /games/{gameId}/orders의 body (PRD "주문"). */
public record PlaceOrderRequest(String clientOrderId, String companyCode, Side side, Integer quantity) {
}
