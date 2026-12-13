package com.if1997.market.dto;

/** COMPANY_DEFAULTED { companyCode, turn, week }. */
public record CompanyDefaultedPayload(String companyCode, int turn, int week) {
}
