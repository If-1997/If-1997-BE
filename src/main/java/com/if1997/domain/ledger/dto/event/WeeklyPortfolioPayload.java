package com.if1997.domain.ledger.dto.event;

/** 공개된 주봉과 같은 시점의 평가액. 해당 자리의 개인 큐로만 보낸다. */
public record WeeklyPortfolioPayload(int turn, int week, long valuation, long totalAsset) {
}
