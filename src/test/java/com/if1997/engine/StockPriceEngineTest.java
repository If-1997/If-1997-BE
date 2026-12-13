package com.if1997.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.data.Offset.offset;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.if1997.contract.model.BoomSector;
import com.if1997.contract.model.Candle;
import com.if1997.contract.model.GameScript;
import com.if1997.contract.model.NewsEvent;
import com.if1997.contract.model.NewsTarget;
import com.if1997.contract.model.RumorEvent;
import com.if1997.contract.model.Scenario;

class StockPriceEngineTest {

	private final StockPriceEngine engine = new StockPriceEngine();

	@Test
	void 같은_seed로_생성하면_항상_같은_결과가_나온다() {
		GameScript a = engine.generate(42L, 4);
		GameScript b = engine.generate(42L, 4);

		assertThat(a).isEqualTo(b);
	}

	@Test
	void 많은_seed에서_18가지_시나리오_조합이_모두_나온다() {
		Set<Scenario> scenarios = new HashSet<>();
		for (long seed = 0; seed < 2000; seed++) {
			scenarios.add(engine.generate(seed, 4).scenario());
		}

		assertThat(scenarios).hasSize(18);
	}

	@Test
	void 회사마다_주봉이_520개_생성된다() {
		GameScript script = engine.generate(1L, 4);

		for (Company company : Company.values()) {
			assertThat(script.candles().get(company.code())).hasSize(520);
		}
	}

	@Test
	void 일턴_일주차_시가는_회사의_basePrice다() {
		GameScript script = engine.generate(1L, 4);

		for (Company company : Company.values()) {
			Candle firstWeek = script.candles().get(company.code()).get(0);
			assertThat(firstWeek.open()).isEqualTo(company.basePrice());
		}
	}

	@Test
	void 매주_시가는_이전_주_종가와_같다() {
		GameScript script = engine.generate(7L, 4);

		for (Company company : Company.values()) {
			List<Candle> weeks = script.candles().get(company.code());
			for (int i = 1; i < weeks.size(); i++) {
				assertThat(weeks.get(i).open()).isEqualTo(weeks.get(i - 1).close());
			}
		}
	}

	@Test
	void 모든_캔들의_저가와_고가는_시가_종가를_포함한다() {
		for (long seed = 0; seed < 50; seed++) {
			GameScript script = engine.generate(seed, 4);
			for (Company company : Company.values()) {
				for (Candle candle : script.candles().get(company.code())) {
					assertThat(candle.low()).isLessThanOrEqualTo(Math.min(candle.open(), candle.close()));
					assertThat(candle.high()).isGreaterThanOrEqualTo(Math.max(candle.open(), candle.close()));
				}
			}
		}
	}

	@Test
	void 턴마다_뉴스는_2개다() {
		GameScript script = engine.generate(3L, 4);

		for (int year = 1; year <= 10; year++) {
			assertThat(script.news().get(year)).hasSize(2);
		}
	}

	@Test
	void 턴마다_자리_수만큼_소문이_생성된다() {
		for (int seatCount : List.of(1, 2, 3, 4)) {
			GameScript script = engine.generate(5L, seatCount);
			for (int year = 1; year <= 10; year++) {
				assertThat(script.rumors().get(year)).hasSize(seatCount);
			}
		}
	}

	@Test
	void 소문은_진짜와_가짜가_둘_다_나온다() {
		boolean sawGenuine = false;
		boolean sawFake = false;
		for (long seed = 0; seed < 200 && !(sawGenuine && sawFake); seed++) {
			GameScript script = engine.generate(seed, 4);
			for (List<RumorEvent> yearRumors : script.rumors().values()) {
				for (RumorEvent rumor : yearRumors) {
					if (rumor.genuine()) {
						sawGenuine = true;
					} else {
						sawFake = true;
					}
				}
			}
		}

		assertThat(sawGenuine).isTrue();
		assertThat(sawFake).isTrue();
	}

	@Test
	void 같은_seed는_인원수와_무관하게_시나리오와_뉴스가_같다() {
		// 실제 검증기를 쓰면 seatCount에 따라 "같은 해 같은 회사 소문 방향 충돌" 검증 결과가
		// 달라져 재시도 횟수(= 최종적으로 쓰이는 내부 seed)가 seatCount마다 달라질 수 있다.
		// 이 테스트는 그 재시도 레이어가 아니라 "RNG 스트림을 분리했다"는 메커니즘 자체를
		// 검증하는 것이라, 항상 통과하는 가짜 검증기로 재시도를 꺼서 attempt=0으로 고정한다.
		StockPriceEngine isolated = new StockPriceEngine(new ScenarioConfig(), FakeScenarioValidators.alwaysValid());
		GameScript twoSeats = isolated.generate(99L, 2);
		GameScript fourSeats = isolated.generate(99L, 4);

		assertThat(fourSeats.scenario()).isEqualTo(twoSeats.scenario());
		assertThat(fourSeats.news()).isEqualTo(twoSeats.news());
	}

	@Test
	void seatCount가_음수여도_예외_없이_빈_소문_리스트를_반환한다() {
		GameScript script = engine.generate(1L, -1);

		for (int year = 1; year <= 10; year++) {
			assertThat(script.rumors().get(year)).isEmpty();
		}
	}

	@Test
	void seatCount가_0이어도_예외없이_빈_소문_리스트를_반환한다() {
		GameScript script = engine.generate(1L, 0);

		for (int year = 1; year <= 10; year++) {
			assertThat(script.rumors().get(year)).isEmpty();
		}
	}

	@Test
	void SECTOR_뉴스는_같은_뜨는_업종의_회사_전부에_적용된다() {
		assertThat(engine.companiesInBoomSector(BoomSector.EXPORT)).hasSize(2);
		assertThat(engine.companiesInBoomSector(BoomSector.DOMESTIC)).hasSize(3);
		assertThat(engine.companiesInBoomSector(BoomSector.INTERNET)).hasSize(1);
	}

	@Test
	void SECTOR_뉴스의_targetId는_회사_코드가_아니라_뜨는_업종_이름이다() {
		Set<String> boomSectorNames = new HashSet<>();
		for (BoomSector boomSector : BoomSector.values()) {
			boomSectorNames.add(boomSector.name());
		}

		boolean sawSectorNews = false;
		for (long seed = 0; seed < 200; seed++) {
			GameScript script = engine.generate(seed, 4);
			for (List<NewsEvent> yearNews : script.news().values()) {
				for (NewsEvent news : yearNews) {
					if (news.target() == NewsTarget.SECTOR) {
						sawSectorNews = true;
						assertThat(news.targetId()).isIn(boomSectorNames);
					}
				}
			}
		}

		assertThat(sawSectorNews).isTrue();
	}

	@Test
	void 검증에_실패하면_seed를_1_올려서_다시_만든다() {
		StockPriceEngine failsOnce = new StockPriceEngine(new ScenarioConfig(), FakeScenarioValidators.failsOnFirstCallThenValid());
		StockPriceEngine alwaysValid = new StockPriceEngine(new ScenarioConfig(), FakeScenarioValidators.alwaysValid());

		GameScript retried = failsOnce.generate(10L, 4);
		GameScript expected = alwaysValid.generate(11L, 4);

		assertThat(retried).isEqualTo(expected);
	}

	@Test
	void 모든_시도가_검증에_실패하면_명확한_예외를_던진다() {
		FakeScenarioValidators.CountingValidator alwaysFails = FakeScenarioValidators.alwaysFails();
		StockPriceEngine engine = new StockPriceEngine(new ScenarioConfig(), alwaysFails);

		assertThatThrownBy(() -> engine.generate(1L, 4))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("100");
		assertThat(alwaysFails.callCount).isEqualTo(100);
	}

	@Test
	void 부도_기준선_아래로_떨어지면_그_주부터_계속_0원이다() {
		// 실제 검증기를 거치면 "부도 2개 이상"은 재생성으로 걸러지지만 "부도 1개"는 정상
		// 결과로 받아들여지므로, alwaysValid로 재시도를 꺼서 부도 발생 자체만 관찰한다.
		StockPriceEngine isolated = new StockPriceEngine(new ScenarioConfig(), FakeScenarioValidators.alwaysValid());

		for (long seed = 0; seed < 300; seed++) {
			GameScript script = isolated.generate(seed, 4);
			if (script.defaults().isEmpty()) {
				continue;
			}
			for (Map.Entry<String, Integer> entry : script.defaults().entrySet()) {
				List<Candle> candles = script.candles().get(entry.getKey());
				int defaultWeek = entry.getValue();

				if (defaultWeek >= 2) {
					assertThat(candles.get(defaultWeek - 2).close()).isGreaterThan(0L);
				}
				assertThat(candles.get(defaultWeek - 1).close()).isZero();
				for (int week = defaultWeek + 1; week <= 520; week++) {
					assertThat(candles.get(week - 1).open()).isZero();
					assertThat(candles.get(week - 1).close()).isZero();
				}
			}
			return;
		}
		throw new AssertionError("300개 seed 안에서 부도가 한 번도 안 나서 검증 못 함");
	}

	@Test
	void 부도가_아닌_주는_변동폭이_상한_하한을_벗어나지_않는다() {
		double maxSwing = 0.30;
		for (long seed = 0; seed < 100; seed++) {
			GameScript script = engine.generate(seed, 4);
			for (List<Candle> candles : script.candles().values()) {
				for (Candle candle : candles) {
					if (candle.open() == 0 || candle.close() == 0) {
						continue; // 이미 부도났거나, 이번 주에 부도 처리된 캔들은 캡 예외 대상
					}
					double ratio = (double) candle.close() / candle.open();
					assertThat(ratio).isBetween(1 - maxSwing - 0.01, 1 + maxSwing + 0.01);
				}
			}
		}
	}

	@Test
	void 변동성은_연_단위_값을_루트52로_나눈_주_단위_표준편차로_환산된다() {
		for (Company company : Company.values()) {
			double expected = company.volatility() / Math.sqrt(52);
			assertThat(engine.weeklyVolatility(company)).isCloseTo(expected, offset(1e-12));
			assertThat(engine.weeklyVolatility(company)).isLessThan(company.volatility());
		}
	}

	@Test
	void 부도_기준선은_기준가가_아주_낮아도_항상_1원_이상이다() {
		// floor_ratio(0.15) * basePrice가 0.5 미만으로 반올림돼 0이 되는 극단적인 기준가에서도
		// 기준선이 0이 아니라 1이어야 한다 — 0이면 변동폭 캡 때문에 영원히 부도가 안 남(리뷰 지적).
		for (long basePrice : List.of(1L, 2L, 3L, 6_000L, 20_000L)) {
			assertThat(engine.defaultFloor(basePrice)).isGreaterThanOrEqualTo(1L);
		}
	}

	@Test
	void 실제_검증기로_많은_seed를_돌려도_평균_재시도_횟수가_과도하게_늘지_않는다() {
		int seedCount = 100;
		long totalAttempts = 0;
		for (long seed = 0; seed < seedCount; seed++) {
			FakeScenarioValidators.CountingValidator counting = FakeScenarioValidators.countingReal();
			StockPriceEngine countedEngine = new StockPriceEngine(new ScenarioConfig(), counting);
			countedEngine.generate(seed * 97 + 1, 4);
			totalAttempts += counting.callCount;
		}

		// 시뮬레이션 기준 기대값은 3~4회(PR 설명 참고). 상수를 재조정하면서 재시뮬레이션을
		// 안 하면 실패율이 조용히 치솟을 수 있는데, 그러면 평균 재시도 횟수가 크게 뛴다 —
		// 10이면 이미 심각한 회귀라고 볼 수 있는 여유 있는 상한.
		double averageAttempts = (double) totalAttempts / seedCount;
		assertThat(averageAttempts).isLessThan(10.0);
	}

	@Test
	void 캔들이_0원이면_항상_부도_기록을_거친다() {
		StockPriceEngine isolated = new StockPriceEngine(new ScenarioConfig(), FakeScenarioValidators.alwaysValid());

		for (long seed = 0; seed < 300; seed++) {
			GameScript script = isolated.generate(seed, 4);
			for (Map.Entry<String, List<Candle>> entry : script.candles().entrySet()) {
				Integer defaultWeek = script.defaults().get(entry.getKey());
				for (Candle candle : entry.getValue()) {
					if (candle.close() == 0) {
						assertThat(defaultWeek).isNotNull();
						assertThat(candle.week()).isGreaterThanOrEqualTo(defaultWeek);
					}
				}
			}
		}
	}
}
