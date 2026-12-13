package com.if1997.engine;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.if1997.contract.model.BoomSector;
import com.if1997.contract.model.Candle;
import com.if1997.contract.model.CrisisSeverity;
import com.if1997.contract.model.Direction;
import com.if1997.contract.model.GameScript;
import com.if1997.contract.model.NewsEvent;
import com.if1997.contract.model.RecoverySpeed;
import com.if1997.contract.model.RumorEvent;
import com.if1997.contract.model.Scenario;

class ScenarioValidatorTest {

	private final ScenarioValidator validator = new ScenarioValidator();
	private static final Scenario SCENARIO = new Scenario(CrisisSeverity.NORMAL, RecoverySpeed.FAST, BoomSector.EXPORT);

	/** 다른 규칙을 테스트할 때 "회복 비율 미달"이 섞여 들어오지 않도록, 바닥(10,000) 대비 충분히 회복한 픽스처. */
	private List<Candle> recoveredCandles(int weeks) {
		return recoveredCandles(weeks, 15_000);
	}

	private List<Candle> recoveredCandles(int weeks, long finalPrice) {
		List<Candle> candles = new ArrayList<>();
		for (int week = 1; week < weeks; week++) {
			candles.add(new Candle(week, 10_000, 10_000, 10_000, 10_000));
		}
		candles.add(new Candle(weeks, finalPrice, finalPrice, finalPrice, finalPrice));
		return candles;
	}

	private List<Candle> flatCandles(long price, int weeks) {
		List<Candle> candles = new ArrayList<>();
		for (int week = 1; week <= weeks; week++) {
			candles.add(new Candle(week, price, price, price, price));
		}
		return candles;
	}

	private GameScript script(Map<String, List<Candle>> candles, Map<Integer, List<RumorEvent>> rumors,
			Map<String, Integer> defaults) {
		Map<Integer, List<NewsEvent>> news = Map.of(1, List.of());
		return new GameScript(SCENARIO, candles, news, rumors, defaults);
	}

	@Test
	void 시장_평균이_바닥보다_충분히_회복되지_않으면_위반이다() {
		Map<String, List<Candle>> candles = new LinkedHashMap<>();
		List<Candle> weak = new ArrayList<>(flatCandles(10_000, 519));
		weak.add(new Candle(520, 10_500, 10_500, 10_500, 10_500)); // 바닥(10,000) 대비 1.05배 — 1.1 미달
		candles.put("A", weak);

		List<String> violations = validator.validate(script(candles, Map.of(), Map.of()));

		assertThat(violations).isNotEmpty();
	}

	@Test
	void 시장_평균이_충분히_회복되면_위반이_아니다() {
		Map<String, List<Candle>> candles = Map.of("A", recoveredCandles(520));

		List<String> violations = validator.validate(script(candles, Map.of(), Map.of()));

		assertThat(violations).isEmpty();
	}

	@Test
	void 부도가_0개나_1개면_위반이_아니다() {
		Map<String, List<Candle>> candles = Map.of("A", recoveredCandles(520));

		assertThat(validator.validate(script(candles, Map.of(), Map.of()))).isEmpty();
		assertThat(validator.validate(script(candles, Map.of(), Map.of("A", 10)))).isEmpty();
	}

	@Test
	void 부도가_2개_이상이면_위반이다() {
		Map<String, List<Candle>> candles = Map.of("A", recoveredCandles(520));
		Map<String, Integer> defaults = Map.of("A", 10, "B", 20);

		List<String> violations = validator.validate(script(candles, Map.of(), defaults));

		assertThat(violations).isNotEmpty();
	}

	@Test
	void 같은_해_같은_회사에_방향이_다른_진짜_소문이_있으면_위반이다() {
		Map<String, List<Candle>> candles = Map.of("A", recoveredCandles(520));
		Map<Integer, List<RumorEvent>> rumors = Map.of(1, List.of(
				new RumorEvent("A", Direction.UP, true),
				new RumorEvent("A", Direction.DOWN, true)));

		List<String> violations = validator.validate(script(candles, rumors, Map.of()));

		assertThat(violations).isNotEmpty();
	}

	@Test
	void 가짜_소문끼리_방향이_달라도_위반이_아니다() {
		Map<String, List<Candle>> candles = Map.of("A", recoveredCandles(520));
		Map<Integer, List<RumorEvent>> rumors = Map.of(1, List.of(
				new RumorEvent("A", Direction.UP, false),
				new RumorEvent("A", Direction.DOWN, false)));

		List<String> violations = validator.validate(script(candles, rumors, Map.of()));

		assertThat(violations).isEmpty();
	}

	@Test
	void 부도_아닌_회사의_종가가_1원_미만이면_위반이다() {
		Map<String, List<Candle>> candles = new LinkedHashMap<>();
		List<Candle> zeroed = new ArrayList<>(recoveredCandles(519));
		zeroed.add(new Candle(520, 0, 0, 0, 0)); // 부도 기록 없이 0원
		candles.put("A", zeroed);

		List<String> violations = validator.validate(script(candles, Map.of(), Map.of()));

		assertThat(violations).isNotEmpty();
	}

	@Test
	void 부도난_회사는_종가_0원이어도_면제된다() {
		// 회사를 2개 둬서 A 혼자 0원이 돼도 평균(=시장 평균, checkRecovery가 쓰는 값)이
		// 0으로 꺼지지 않게 한다 — B가 충분히 강하게 회복하면 A가 0이어도 평균 자체는
		// 여전히 바닥(둘 다 10,000이던 시절) 대비 충분히 회복된 상태로 남는다.
		Map<String, List<Candle>> candles = new LinkedHashMap<>();
		List<Candle> zeroed = new ArrayList<>(recoveredCandles(519));
		zeroed.add(new Candle(520, 0, 0, 0, 0));
		candles.put("A", zeroed);
		candles.put("B", recoveredCandles(520, 50_000));

		List<String> violations = validator.validate(script(candles, Map.of(), Map.of("A", 520)));

		assertThat(violations).isEmpty();
	}

	@Test
	void 부도난_회사라도_부도_이전_주차의_최저가_위반은_잡아낸다() {
		// A가 520주차에 부도난 것으로 기록돼 있어도, 그보다 앞선 519주차가 (버그로) 0원이면
		// 면제 대상이 아니라 위반이어야 한다 — 회사 전체를 통째로 면제하면 이 off-by-one류
		// 버그를 놓친다(리뷰 지적).
		Map<String, List<Candle>> candles = new LinkedHashMap<>();
		List<Candle> buggy = new ArrayList<>(recoveredCandles(518));
		buggy.add(new Candle(519, 0, 0, 0, 0)); // 부도 이전인데 0원 — 버그 상황을 흉내냄
		buggy.add(new Candle(520, 0, 0, 0, 0));
		candles.put("A", buggy);
		candles.put("B", recoveredCandles(520, 50_000));

		List<String> violations = validator.validate(script(candles, Map.of(), Map.of("A", 520)));

		assertThat(violations).isNotEmpty();
	}

	@Test
	void 회사가_없으면_예외_없이_위반도_없다() {
		List<String> violations = validator.validate(script(Map.of(), Map.of(), Map.of()));

		assertThat(violations).isEmpty();
	}
}
