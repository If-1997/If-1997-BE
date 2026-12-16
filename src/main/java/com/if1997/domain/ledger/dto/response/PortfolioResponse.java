package com.if1997.domain.ledger.dto.response;

import java.util.Map;

/** GET /games/{gameId}/portfolio의 응답 (F8-5: 현금, 회사별 보유 수량, 평가 금액, 총자산, 긴급 매도 남은 횟수). */
public record PortfolioResponse(long cash, Map<String, Integer> holdings, int emergencySellsLeft, long valuation,
		long totalAsset) {
}
