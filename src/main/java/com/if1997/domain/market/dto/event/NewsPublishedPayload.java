package com.if1997.domain.market.dto.event;

import java.util.List;
import java.util.Map;

import com.if1997.contract.model.Direction;
import com.if1997.contract.model.NewsTarget;

/** NEWS_PUBLISHED { turn, news: [{ target, targetId, direction, strength, headline, body }], startPrices }. */
public record NewsPublishedPayload(int turn, List<NewsItem> news, Map<String, Long> startPrices) {

	public record NewsItem(
			NewsTarget target, String targetId, Direction direction, int strength, String headline, String body) {
	}
}
