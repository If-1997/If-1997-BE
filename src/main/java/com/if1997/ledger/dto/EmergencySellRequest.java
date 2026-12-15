package com.if1997.ledger.dto;

/** POST /games/{gameId}/emergency-sell의 body (PRD F8-6). */
public record EmergencySellRequest(String clientOrderId, String companyCode) {
}
