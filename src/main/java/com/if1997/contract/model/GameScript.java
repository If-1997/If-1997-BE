package com.if1997.contract.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 엔진(5)이 게임 시작 때 만든 10년치 결과 (PRD "게임 중 메모리 상태").
 * 서버 밖으로 나가지 않는다 — 6 시장 공개가 공개된 부분만 걸러서 내보낸다 (S2).
 * candles는 companyCode별 520주 전체, news/rumors는 turn(1~10)별 목록이다.
 * defaults는 companyCode → 처음 부도난 전체 주차(1~520)이고, 부도 안 난 회사는 키가 없다 (F5-4).
 * events(돌발 사건, P2)는 아직 없다 — 해당 기능 이슈에서 추가한다.
 *
 * 다른 모듈·요청에서 공유·캐싱될 수 있어, 바깥 Map뿐 아니라 안의 List도 전부 불변으로 만든다
 * (얕은 불변성만으로는 {@code candles().get(code).clear()} 같은 호출로 조용히 깨질 수 있다).
 * {@code Map.copyOf}는 JEP 269에 따라 반복 순서를 JVM마다 무작위화하므로 쓰지 않는다 —
 * 삽입 순서를 그대로 보존해야 "같은 seed → 같은 결과"(S4)가 순회 결과에도 그대로 성립한다.
 */
public record GameScript(
		Scenario scenario,
		Map<String, List<Candle>> candles,
		Map<Integer, List<NewsEvent>> news,
		Map<Integer, List<RumorEvent>> rumors,
		Map<String, Integer> defaults) {

	public GameScript {
		candles = immutableOrdered(candles);
		news = immutableOrdered(news);
		rumors = immutableOrdered(rumors);
		defaults = immutableFlat(defaults);
	}

	private static <K, V> Map<K, List<V>> immutableOrdered(Map<K, List<V>> source) {
		Map<K, List<V>> ordered = new LinkedHashMap<>();
		for (Map.Entry<K, List<V>> entry : source.entrySet()) {
			ordered.put(entry.getKey(), List.copyOf(entry.getValue()));
		}
		return Collections.unmodifiableMap(ordered);
	}

	private static <K, V> Map<K, V> immutableFlat(Map<K, V> source) {
		return Collections.unmodifiableMap(new LinkedHashMap<>(source));
	}
}
