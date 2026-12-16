package com.if1997.contract.market;

import java.util.List;

import com.if1997.contract.model.Direction;
import com.if1997.contract.model.NewsTarget;

public interface MarketContent {
	record News(String id, String headline, String body) {}
	record Rumor(String text) {}

	List<News> findNewsTemplates(NewsTarget target, String targetId, Direction direction, int strength);
	List<Rumor> findRumorTemplates(String companyCode, Direction direction);
}
