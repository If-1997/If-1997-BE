package com.if1997.domain.ledger.dto.request;

/** POST /games/{gameId}/emergency-sell의 body (PRD F8-6). */
public record EmergencySellRequest(String clientOrderId, String companyCode) {
}
