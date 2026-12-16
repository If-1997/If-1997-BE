package com.if1997.domain.market.dto.event;

/** COMPANY_DEFAULTED { companyCode, turn, week }. */
public record CompanyDefaultedPayload(String companyCode, int turn, int week) {
}
