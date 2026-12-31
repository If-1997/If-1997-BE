package com.if1997.domain.market.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.if1997.contract.engine.ScenarioProvider;
import com.if1997.contract.market.MarketContent;
import com.if1997.contract.model.Direction;
import com.if1997.contract.model.GameRules;
import com.if1997.contract.model.GameScript;
import com.if1997.contract.model.NewsEvent;
import com.if1997.contract.model.NewsTarget;
import com.if1997.domain.market.dto.event.NewsPublishedPayload.NewsItem;

/** 방송과 상태 복구가 같은 뉴스 문구 및 부도 기업 대체 규칙을 사용한다. */
record MarketNews(MarketContent contentService, ScenarioProvider scenarioConfig) {
	List<NewsItem> newsItemsOf(MarketState state, int turn) {
		GameScript script = state.script();
		List<NewsEvent> events = script.news().get(turn);
		List<NewsItem> items = new ArrayList<>(events.size());
		Set<String> usedTemplateIds = new HashSet<>();
		for (NewsEvent event : events) {
			NewsEvent effective = isAlreadyDefaulted(state, event, turn) ? asMarketNews(event, script, turn) : event;
			List<MarketContent.News> templates = contentService.findNewsTemplates(
					effective.target(), effective.targetId(), effective.direction(), effective.strength());
			MarketContent.News template = pickUnused(templates, usedTemplateIds,
					turn, effective.target().name(), effective.targetId(), effective.direction().name(), effective.strength());
			usedTemplateIds.add(template.id());
			items.add(new NewsItem(
					effective.target(), effective.targetId(), effective.direction(), effective.strength(),
					template.headline(), template.body()));
		}
		return items;
	}


	/** 이미 부도난 회사의 뉴스는 엔진에 영향을 주지 않고 표시할 때만 시장 뉴스로 바꾼다. */
	boolean isAlreadyDefaulted(MarketState state, NewsEvent event, int turn) {
		if (event.target() != NewsTarget.COMPANY) {
			return false;
		}
		Integer defaultWeek = state.script().defaults().get(event.targetId());
		if (defaultWeek == null) {
			return false;
		}
		int globalWeekAtTurnStart = (turn - 1) * GameRules.WEEKS_PER_TURN;
		return globalWeekAtTurnStart >= defaultWeek;
	}

	/**
	 * COMPANY 뉴스의 방향은 그 회사 하나의 거시 요인(수출비중·빚 민감도·업종 보너스까지 섞인
	 * {@code StockPriceEngine.macroDrift})을 기준으로 정해진 것이라, 시장 전체의 거시 성장률
	 * m_y와는 같지 않을 수 있다 — 그대로 MARKET 뉴스에 재사용하면 그 해 실제 흐름과 반대
	 * 방향을 보여줄 수 있다(PRD F6-2 위반, 리뷰에서 지적됨). 그래서 시장 전체로 바꿀 때는
	 * {@link ScenarioProvider}로 그 해 거시 성장률을 다시 구해 방향을 새로 정한다 — {@code StockPriceEngine.directionFor}와 같은 부호 규칙이지만, 0 판정은 엄밀한 {@code ==0.0}
	 * 비교를 쓰고(directionFor의 1e-12 허용오차와는 다른 기준이다) 동전 던지기 대신 결정론적
	 * 해시 선택({@link #pick})을 쓴다. 세기는 원래 값을 그대로 쓴다.
	 * 패키지 전용 — 테스트에서 변환 결과를 직접 확인한다.
	 */
	NewsEvent asMarketNews(NewsEvent event, GameScript script, int turn) {
		double marketGrowth = scenarioConfig.marketGrowth(script.scenario(), turn);
		Direction direction;
		if (marketGrowth > 0) {
			direction = Direction.UP;
		} else if (marketGrowth < 0) {
			direction = Direction.DOWN;
		} else {
			direction = pick(List.of(Direction.UP, Direction.DOWN), turn, "market-substitute-coinflip");
		}
		return new NewsEvent(NewsTarget.MARKET, null, direction, event.strength());
	}

	/**
	 * keyParts가 전부 이미 결정론적인 값들이라, 같은 GameScript에 대해서는 항상 같은 인덱스가 나온다.
	 * 패키지 전용 — 테스트에서 이 결정론적 선택 자체를 직접 확인한다.
	 */
	static <T> T pick(List<T> candidates, Object... keyParts) {
		int index = Math.floorMod(Objects.hash(keyParts), candidates.size());
		return candidates.get(index);
	}

	/**
	 * usedIds에 없는 것들 중에서 고른다 — 전부 이미 썼으면(이론상으로만 가능) 원래 후보 전체에서 고른다.
	 * 패키지 전용 — 테스트에서 "같은 턴 안 중복 방지" 자체를 직접 확인한다.
	 */
	static MarketContent.News pickUnused(List<MarketContent.News> candidates, Set<String> usedIds,
			Object... keyParts) {
		List<MarketContent.News> unused = candidates.stream().filter(t -> !usedIds.contains(t.id())).toList();
		List<MarketContent.News> pool = unused.isEmpty() ? candidates : unused;
		return pick(pool, keyParts);
	}
}
