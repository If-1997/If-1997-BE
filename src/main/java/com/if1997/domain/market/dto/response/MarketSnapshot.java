package com.if1997.domain.market.dto.response;

import java.util.List;
import java.util.Set;

import com.if1997.contract.model.Phase;
import com.if1997.domain.market.dto.event.CandlePayload;
import com.if1997.domain.market.dto.event.NewsPublishedPayload;
import com.if1997.domain.market.dto.event.RumorReceivedPayload;

/** GET /games/{gameId}/state의 market 키. 공개된 주봉까지만, 내 소문만, 지난 뉴스, 이미 드러난 부도만 담는다 —
 * reveal·시나리오 같은 미래 정보는 필드 자체가 없다 (S2). */
public record MarketSnapshot(
		int currentTurn,
		Phase currentPhase,
		List<CandlePayload> revealedCandles,
		List<NewsPublishedPayload> news,
		List<RumorReceivedPayload> myRumors,
		Set<String> defaultedCompanies) {
}
