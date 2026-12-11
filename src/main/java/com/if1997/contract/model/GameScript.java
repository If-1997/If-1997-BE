package com.if1997.contract.model;

import java.util.List;
import java.util.Map;

/**
 * 엔진(5)이 게임 시작 때 만든 10년치 결과 (PRD "게임 중 메모리 상태").
 * 서버 밖으로 나가지 않는다 — 6 시장 공개가 공개된 부분만 걸러서 내보낸다 (S2).
 * candles는 companyCode별 520주 전체, news/rumors는 turn(1~10)별 목록이다.
 * events(돌발 사건, P2)와 defaults(부도, F5-4)는 아직 없다 — 해당 기능 이슈에서 추가한다.
 */
public record GameScript(
		Scenario scenario,
		Map<String, List<Candle>> candles,
		Map<Integer, List<NewsEvent>> news,
		Map<Integer, List<RumorEvent>> rumors) {

	public GameScript {
		candles = Map.copyOf(candles);
		news = Map.copyOf(news);
		rumors = Map.copyOf(rumors);
	}
}
