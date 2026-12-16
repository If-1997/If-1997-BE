package com.if1997.domain.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.data.Offset.offset;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.if1997.contract.model.BoomSector;
import com.if1997.contract.model.Candle;
import com.if1997.contract.model.CrisisSeverity;
import com.if1997.contract.model.Direction;
import com.if1997.contract.model.GameScript;
import com.if1997.contract.model.NewsEvent;
import com.if1997.contract.model.NewsTarget;
import com.if1997.contract.model.RecoverySpeed;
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
		// 실제 검증기를 쓰면 소문이 주는 가격 충격이 seatCount에 따라 달라져(소문 추첨 횟수
		// 자체가 좌석 수만큼이라) checkRecovery/checkDefaultCount 통과 여부가 달라지고, 그래서
		// 재시도 횟수(= 최종적으로 쓰이는 내부 seed)가 seatCount마다 달라질 수 있다. 이 테스트는
		// 그 재시도 레이어가 아니라 "RNG 스트림을 분리했다"는 메커니즘 자체를 검증하는 것이라,
		// 항상 통과하는 가짜 검증기로 재시도를 꺼서 attempt=0으로 고정한다.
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
	@DisplayName("뜨는 업종과 일치해도 위기 초반엔 거시 방향이 DOWN일 수 있다 (정보 누출 방지, 이슈 #81)")
	void 뜨는_업종과_일치해도_위기_초반엔_방향이_DOWN일_수_있다() {
		// 전에는 SECTOR·COMPANY 뉴스 방향이 "뜨는 업종과 일치하면 항상 UP"이라는 고정값이라,
		// 뉴스만 보고 그 해의 뜨는 업종을 추론할 수 있었다. 이제는 실제 거시 방향(macroDrift)을
		// 쓰므로, 뜨는 업종에 속해도 위기가 한창일 땐 순효과가 음수일 수 있다.
		Scenario strongCrisisExportBoom = new Scenario(CrisisSeverity.STRONG, RecoverySpeed.SLOW, BoomSector.EXPORT);
		Random unused = new Random(1L);

		for (Company company : List.of(Company.NEULBOM, Company.BYEOLBIT)) {
			assertThat(company.boomSector()).isEqualTo(BoomSector.EXPORT);
			double drift = engine.macroDrift(strongCrisisExportBoom, company, 1);
			assertThat(drift).isNegative();
			assertThat(engine.directionFor(unused, drift)).isEqualTo(Direction.DOWN);
		}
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
	@DisplayName("emptyShocks는 회사마다 주 단위(520) 길이의 배열을 만든다")
	void emptyShocksCreatesWeekLengthArrayPerCompany() {
		Map<Company, double[]> shocks = engine.emptyShocks();

		for (Company company : Company.values()) {
			assertThat(shocks.get(company)).hasSize(520);
		}
	}

	@Test
	@DisplayName("applyWeeklyShock은 지정한 구간에만 magnitude/durationWeeks만큼 매주 균등하게 더한다")
	void applyWeeklyShockSpreadsEvenlyAcrossTheWindow() {
		Map<Company, double[]> shocks = engine.emptyShocks();
		Company company = Company.values()[0];

		engine.applyWeeklyShock(shocks, List.of(company), 0.12, 10, 4);

		double[] arr = shocks.get(company);
		for (int week = 10; week <= 13; week++) {
			assertThat(arr[week - 1]).isCloseTo(0.03, offset(1e-12));
		}
	}

	@Test
	@DisplayName("applyWeeklyShock은 구간 밖의 주에는 영향을 주지 않는다")
	void applyWeeklyShockDoesNotAffectWeeksOutsideTheWindow() {
		Map<Company, double[]> shocks = engine.emptyShocks();
		Company company = Company.values()[0];

		engine.applyWeeklyShock(shocks, List.of(company), 0.12, 10, 4);

		double[] arr = shocks.get(company);
		assertThat(arr[8]).isZero(); // 9주차 (구간 밖)
		assertThat(arr[13]).isZero(); // 14주차 (구간 밖)
	}

	@Test
	@DisplayName("applyWeeklyShock은 영향받는 회사가 여럿이면 모두에게 같은 크기·같은 구간으로 적용된다")
	void applyWeeklyShockAppliesSameMagnitudeToAllAffectedCompanies() {
		Map<Company, double[]> shocks = engine.emptyShocks();
		List<Company> affected = engine.companiesInBoomSector(BoomSector.DOMESTIC);

		engine.applyWeeklyShock(shocks, affected, -0.08, 20, 4);

		for (Company company : affected) {
			assertThat(shocks.get(company)[19]).isCloseTo(-0.02, offset(1e-12));
			assertThat(shocks.get(company)[22]).isCloseTo(-0.02, offset(1e-12));
		}
	}

	@Test
	@DisplayName("applyWeeklyShock은 겹치는 구간에 여러 번 적용하면 누적된다")
	void applyWeeklyShockAccumulatesWhenWindowsOverlap() {
		Map<Company, double[]> shocks = engine.emptyShocks();
		Company company = Company.values()[0];

		engine.applyWeeklyShock(shocks, List.of(company), 0.08, 10, 4); // 10~13주
		engine.applyWeeklyShock(shocks, List.of(company), 0.04, 12, 4); // 12~15주 (12,13주 겹침)

		double[] arr = shocks.get(company);
		assertThat(arr[9]).isCloseTo(0.02, offset(1e-12)); // 10주: 0.08/4
		assertThat(arr[11]).isCloseTo(0.03, offset(1e-12)); // 12주: 0.08/4 + 0.04/4
		assertThat(arr[14]).isCloseTo(0.01, offset(1e-12)); // 15주: 0.04/4
	}

	@Test
	@DisplayName("주 단위 충격은 더 이상 52로 나뉘지 않고 그 주에 직접 반영된다")
	void weeklyShockIsAddedDirectlyWithoutYearlyAveraging() {
		Scenario scenario = new Scenario(CrisisSeverity.NORMAL, RecoverySpeed.FAST, BoomSector.EXPORT);
		Company company = Company.values()[0];
		double[] baseline = new double[520];
		double[] withShock = new double[520];
		double shockAtWeek100 = 0.02; // 캡(±30%)에 안 걸리는 작은 값
		withShock[99] = shockAtWeek100; // 100주차(인덱스99)에만 직접 넣음
		StockPriceEngine.SurgeSchedule noSurge = new StockPriceEngine.SurgeSchedule(new double[520], new double[520]);

		StockPriceEngine.CandleResult baselineResult =
				engine.generateCandles(new Random(42L), scenario, company, baseline, noSurge);
		StockPriceEngine.CandleResult shockedResult =
				engine.generateCandles(new Random(42L), scenario, company, withShock, noSurge);

		Candle baseWeek100 = baselineResult.candles().get(99);
		Candle shockedWeek100 = shockedResult.candles().get(99);
		double baseReturn = Math.log((double) baseWeek100.close() / baseWeek100.open());
		double shockedReturn = Math.log((double) shockedWeek100.close() / shockedWeek100.open());
		// 가격은 long으로 반올림되므로(원 단위), 로그수익률로 되돌리면 반올림 오차가 섞인다 —
		// "52로 나뉘었다면 0.02/52≈0.00038이 될 값이 그대로 0.02에 가깝다"를 구분하기에는
		// 충분히 타이트하면서도 반올림 오차는 덮는 허용치를 쓴다.
		assertThat(shockedReturn - baseReturn).isCloseTo(shockAtWeek100, offset(1e-3));

		// 100주차 이전엔 두 트랙이 완전히 동일한 가격 경로를 따라야 한다 — shocks 배열이
		// 100주차 전까지는 둘 다 0이라, 그 전엔 "그 해 누적이 미리 새어 들어오는" 효과가 전혀
		// 없어야 한다(더 이상 "그 해 누적 → 52주 분배"가 아니라 그 주에만 꽂히므로).
		for (int week = 1; week < 100; week++) {
			assertThat(shockedResult.candles().get(week - 1)).isEqualTo(baselineResult.candles().get(week - 1));
		}
	}

	@Test
	@DisplayName("directionFor는 drift가 0이 아니면 항상 그 부호와 같은 방향을 돌려준다 (PRD F6-2, 이슈 #60에서 예외를 검토했다가 되돌림)")
	void directionForAlwaysMatchesTheDriftSignWhenNotZero() {
		Random rng = new Random(777L);
		for (int i = 0; i < 5_000; i++) {
			assertThat(engine.directionFor(rng, 1.0)).isEqualTo(Direction.UP);
			assertThat(engine.directionFor(rng, -1.0)).isEqualTo(Direction.DOWN);
		}
	}

	@Test
	@DisplayName("directionFor는 drift가 0이면 절반쯤은 UP, 절반쯤은 DOWN을 돌려준다")
	void directionForIsACoinFlipWhenDriftIsExactlyZero() {
		Random rng = new Random(777L);
		int trials = 5_000;
		long upCount = 0;
		for (int i = 0; i < trials; i++) {
			if (engine.directionFor(rng, 0.0) == Direction.UP) {
				upCount++;
			}
		}

		double upRatio = (double) upCount / trials;
		assertThat(upRatio).isGreaterThan(0.4).isLessThan(0.6);
	}

	@Test
	@DisplayName("directionFor는 절댓값이 1e-12보다 작은 drift도 0으로 보고 동전 던지기를 한다")
	void directionForTreatsNearZeroDriftAsZero() {
		Random rng = new Random(777L);
		int trials = 5_000;
		long upCount = 0;
		for (int i = 0; i < trials; i++) {
			if (engine.directionFor(rng, 5e-13) == Direction.UP) {
				upCount++;
			}
		}

		double upRatio = (double) upCount / trials;
		assertThat(upRatio).isGreaterThan(0.4).isLessThan(0.6);
	}

	@Test
	@DisplayName("directionFor는 절댓값이 1e-12 이상인 drift는 그 부호를 그대로 따른다")
	void directionForFollowsSignJustOutsideEpsilon() {
		Random rng = new Random(777L);

		assertThat(engine.directionFor(rng, 2e-12)).isEqualTo(Direction.UP);
		assertThat(engine.directionFor(rng, -2e-12)).isEqualTo(Direction.DOWN);
	}

	@Test
	void 부도_기준선은_기준가가_아주_낮아도_항상_1원_이상이다() {
		// floor_ratio(0.10) * basePrice가 0.5 미만으로 반올림돼 0이 되는 극단적인 기준가에서도
		// 기준선이 0이 아니라 1이어야 한다 — 0이면 변동폭 캡 때문에 영원히 부도가 안 남(리뷰 지적).
		for (long basePrice : List.of(1L, 2L, 3L, 6_000L, 20_000L)) {
			assertThat(engine.defaultFloor(basePrice)).isGreaterThanOrEqualTo(1L);
		}
	}

	@Test
	void 부도_기준선은_기준가의_10퍼센트다() {
		assertThat(engine.defaultFloor(10_000L)).isEqualTo(1_000L);
		assertThat(engine.defaultFloor(9_000L)).isEqualTo(900L);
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

		// 이슈 #81에서 검증 실패의 지배적 원인이던 "소문 방향 충돌" 규칙을 삭제했다 — 남은 규칙
		// (회복·부도개수)은 원래도 거의 걸리지 않아, 실측(seed 2,000개 기준) 평균 1.005회·
		// 최댓값 2회로 사실상 거의 항상 첫 시도에 통과한다. 10이면 이미 심각한 회귀라고 볼 수
		// 있는 여유 있는 상한.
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

	@Test
	@DisplayName("뉴스 충격 크기는 strength별 확률표에 통계적으로 가깝다 (이슈 #81, Python 시뮬레이션으로 정한 값)")
	void 뉴스_충격_크기는_강도별_확률표에_통계적으로_가깝다() {
		Random rng = new Random(2024L);
		int trials = 200_000;
		double[][] expectedByStrength = {
				{0.75, 0.22, 0.03},
				{0.50, 0.38, 0.12},
				{0.30, 0.45, 0.25},
		};

		for (int strength = 1; strength <= 3; strength++) {
			int[] counts = new int[3];
			for (int i = 0; i < trials; i++) {
				double magnitude = engine.drawNewsMagnitude(rng, strength);
				if (magnitude == 0.03) {
					counts[0]++;
				} else if (magnitude == 0.10) {
					counts[1]++;
				} else if (magnitude == 0.40) {
					counts[2]++;
				} else {
					throw new AssertionError("예상치 못한 충격 크기: " + magnitude);
				}
			}

			double[] expected = expectedByStrength[strength - 1];
			for (int i = 0; i < 3; i++) {
				double ratio = (double) counts[i] / trials;
				assertThat(ratio).isCloseTo(expected[i], offset(0.01));
			}
		}
	}

	@Test
	@DisplayName("소문 적중 확률은 충돌이 없으면 0.75에 가깝다 (이슈 #81)")
	void 소문_적중_확률은_충돌이_없으면_0_75에_가깝다() {
		// 좌석을 1명으로 두면 같은 해에 같은 회사를 노리는 다른 소문이 있을 수 없어, 충돌
		// 해소 로직을 거치지 않고 항상 "비충돌" 경로(독립 적중 롤)만 타게 된다.
		Random rng = new Random(2024L);
		Map<Company, double[]> shocks = engine.emptyShocks();
		int trials = 20_000;
		int genuineCount = 0;
		for (int i = 0; i < trials; i++) {
			List<RumorEvent> events = engine.drawRumors(rng, 1, 1, shocks);
			if (events.get(0).genuine()) {
				genuineCount++;
			}
		}

		double ratio = (double) genuineCount / trials;
		assertThat(ratio).isCloseTo(0.75, offset(0.02));
	}

	@Test
	@DisplayName("drawRumors가 반환하는 리스트는 좌석 순서를 그대로 유지한다")
	void drawRumors가_반환하는_리스트는_좌석_순서를_그대로_유지한다() {
		long seed = 123L;
		int seatCount = 4;
		Random replay = new Random(seed);
		List<Company> expectedCompanies = new ArrayList<>();
		List<Direction> expectedDirections = new ArrayList<>();
		for (int seat = 0; seat < seatCount; seat++) {
			expectedCompanies.add(Company.values()[replay.nextInt(Company.values().length)]);
			expectedDirections.add(replay.nextBoolean() ? Direction.UP : Direction.DOWN);
		}

		Map<Company, double[]> shocks = engine.emptyShocks();
		List<RumorEvent> events = engine.drawRumors(new Random(seed), seatCount, 1, shocks);

		assertThat(events).hasSize(seatCount);
		for (int seat = 0; seat < seatCount; seat++) {
			assertThat(events.get(seat).companyCode()).isEqualTo(expectedCompanies.get(seat).code());
			assertThat(events.get(seat).direction()).isEqualTo(expectedDirections.get(seat));
		}
	}

	@Test
	@DisplayName("같은 해 같은 회사에 방향이 엇갈린 소문이 있으면 한쪽 방향 전원만 genuine=true다 (이슈 #81)")
	void 같은_해_같은_회사에_방향이_엇갈린_소문이_있으면_한쪽만_진짜다() {
		Random rng = new Random(55L);
		Map<Company, double[]> shocks = engine.emptyShocks();
		boolean foundConflict = false;

		for (int trial = 0; trial < 2_000 && !foundConflict; trial++) {
			List<RumorEvent> events = engine.drawRumors(rng, 6, 1, shocks);
			Map<String, List<RumorEvent>> byCompany = events.stream()
					.collect(Collectors.groupingBy(RumorEvent::companyCode));
			for (List<RumorEvent> group : byCompany.values()) {
				boolean hasUp = group.stream().anyMatch(e -> e.direction() == Direction.UP);
				boolean hasDown = group.stream().anyMatch(e -> e.direction() == Direction.DOWN);
				if (hasUp && hasDown) {
					foundConflict = true;
					Direction winner = group.stream().filter(RumorEvent::genuine).findFirst()
							.orElseThrow(() -> new AssertionError("충돌인데 진짜 방향이 하나도 없음")).direction();
					for (RumorEvent event : group) {
						assertThat(event.genuine()).isEqualTo(event.direction() == winner);
					}
				}
			}
		}

		assertThat(foundConflict).isTrue();
	}

	@Test
	@DisplayName("소문 충돌이면 가격 충격은 딱 한 번만 반영된다 (이슈 #81)")
	void 소문_충돌이면_가격_충격은_딱_한_번만_반영된다() {
		Random rng = new Random(55L);
		boolean foundConflict = false;

		for (int trial = 0; trial < 2_000 && !foundConflict; trial++) {
			Map<Company, double[]> shocks = engine.emptyShocks();
			List<RumorEvent> events = engine.drawRumors(rng, 6, 1, shocks);
			Map<String, List<RumorEvent>> byCompany = events.stream()
					.collect(Collectors.groupingBy(RumorEvent::companyCode));
			for (Map.Entry<String, List<RumorEvent>> entry : byCompany.entrySet()) {
				List<RumorEvent> group = entry.getValue();
				boolean hasUp = group.stream().anyMatch(e -> e.direction() == Direction.UP);
				boolean hasDown = group.stream().anyMatch(e -> e.direction() == Direction.DOWN);
				if (hasUp && hasDown) {
					foundConflict = true;
					Direction winner = group.stream().filter(RumorEvent::genuine).findFirst().orElseThrow().direction();
					double expected = (winner == Direction.UP ? 1 : -1) * Math.log(1.10);
					double actual = sum(shocks.get(Company.valueOf(entry.getKey())));
					assertThat(actual).isCloseTo(expected, offset(1e-9));
				}
			}
		}

		assertThat(foundConflict).isTrue();
	}

	@Test
	@DisplayName("충돌이 없는 같은 방향 소문은 효과가 그대로 쌓인다 (이슈 #81)")
	void 충돌_없는_같은_방향_소문은_효과가_그대로_쌓인다() {
		Random rng = new Random(9L);
		boolean found = false;

		for (int trial = 0; trial < 3_000 && !found; trial++) {
			Map<Company, double[]> shocks = engine.emptyShocks();
			List<RumorEvent> events = engine.drawRumors(rng, 6, 1, shocks);
			Map<String, List<RumorEvent>> byCompany = events.stream()
					.collect(Collectors.groupingBy(RumorEvent::companyCode));
			for (Map.Entry<String, List<RumorEvent>> entry : byCompany.entrySet()) {
				List<RumorEvent> group = entry.getValue();
				if (group.size() < 2) {
					continue;
				}
				boolean hasUp = group.stream().anyMatch(e -> e.direction() == Direction.UP);
				boolean hasDown = group.stream().anyMatch(e -> e.direction() == Direction.DOWN);
				if (hasUp && hasDown) {
					continue; // 충돌 케이스는 "딱 한 번만 반영" 테스트에서 따로 확인함
				}
				found = true;
				double expected = group.stream().mapToDouble(e -> {
					int sign = e.direction() == Direction.UP ? 1 : -1;
					return sign * (e.genuine() ? Math.log(1.10) : Math.log(0.85));
				}).sum();
				double actual = sum(shocks.get(Company.valueOf(entry.getKey())));
				assertThat(actual).isCloseTo(expected, offset(1e-9));
			}
		}

		assertThat(found).isTrue();
	}

	private double sum(double[] values) {
		double total = 0.0;
		for (double value : values) {
			total += value;
		}
		return total;
	}

	@Test
	@DisplayName("drawSurges는 발동확률·크기범위·거품확률이 설정값에 통계적으로 가깝다 (이슈 #81, 신규)")
	void drawSurges는_발동확률_크기범위_거품확률이_설정값에_가깝다() {
		Scenario scenario = new Scenario(CrisisSeverity.NORMAL, RecoverySpeed.FAST, BoomSector.EXPORT);
		Random rng = new Random(321L);
		int trials = 2_000;

		int boomActiveYears = 0;
		int boomBubbleYears = 0;
		int normalActiveYears = 0;
		int normalBubbleYears = 0;
		double minMagnitude = Double.MAX_VALUE;
		double maxMagnitude = -Double.MAX_VALUE;

		for (int i = 0; i < trials; i++) {
			StockPriceEngine.SurgeSchedule boom = engine.drawSurges(rng, scenario, Company.NEULBOM); // EXPORT, 뜨는 업종과 일치
			StockPriceEngine.SurgeSchedule normal = engine.drawSurges(rng, scenario, Company.PUREUN); // DOMESTIC, 불일치

			for (int year = 1; year <= 10; year++) {
				int start = (year - 1) * 52;
				double boomWeeklyMagnitude = maxAbsValueInYear(boom.surgePortion(), start);
				if (boomWeeklyMagnitude != 0.0) {
					boomActiveYears++;
					if (maxAbsValueInYear(boom.bubblePortion(), start) != 0.0) {
						boomBubbleYears++;
					}
					double total = boomWeeklyMagnitude * 8;
					minMagnitude = Math.min(minMagnitude, total);
					maxMagnitude = Math.max(maxMagnitude, total);
				}
				if (maxAbsValueInYear(normal.surgePortion(), start) != 0.0) {
					normalActiveYears++;
					if (maxAbsValueInYear(normal.bubblePortion(), start) != 0.0) {
						normalBubbleYears++;
					}
				}
			}
		}

		double boomActivationRatio = (double) boomActiveYears / (trials * 10);
		double normalActivationRatio = (double) normalActiveYears / (trials * 10);
		assertThat(boomActivationRatio).isCloseTo(0.05, offset(0.01));
		assertThat(normalActivationRatio).isCloseTo(0.02, offset(0.01));

		double boomBubbleRatio = (double) boomBubbleYears / boomActiveYears;
		double normalBubbleRatio = (double) normalBubbleYears / normalActiveYears;
		assertThat(boomBubbleRatio).isCloseTo(0.4, offset(0.05));
		assertThat(normalBubbleRatio).isCloseTo(0.7, offset(0.05));

		assertThat(minMagnitude).isGreaterThanOrEqualTo(0.35 - 1e-9);
		assertThat(maxMagnitude).isLessThanOrEqualTo(0.80 + 1e-9);
	}

	/** 그 해(52주) 안에서 절댓값이 가장 큰 값을 돌려준다 — 급등 활성 여부·크기를 윈도우 안
	 * 어느 주에서 터졌는지 모를 때도(시작 주가 매번 랜덤이라) 그 해 하나의 값으로 판정하기 위함이다. */
	private double maxAbsValueInYear(double[] portion, int yearStartIndex) {
		double max = 0.0;
		for (int w = yearStartIndex; w < yearStartIndex + 52; w++) {
			if (Math.abs(portion[w]) > Math.abs(max)) {
				max = portion[w];
			}
		}
		return max;
	}

	@Test
	@DisplayName("거품 급등은 시간이 지나며 되돌아가고, 비거품 급등은 영구히 남는다 (이슈 #81, gap 감쇠)")
	void 거품_급등은_시간이_지나며_되돌아가고_비거품은_유지된다() {
		Scenario scenario = new Scenario(CrisisSeverity.NORMAL, RecoverySpeed.FAST, BoomSector.DOMESTIC);
		Company company = Company.PUREUN; // 변동성이 가장 낮아(0.08) 장기 비교에서 노이즈가 작음
		double[] zeroShocks = new double[520];
		double magnitude = 0.56;
		double perWeek = magnitude / 8;
		double[] surgePortion = new double[520];
		for (int week = 1; week <= 8; week++) {
			surgePortion[week - 1] = perWeek;
		}
		double[] bubblePortionActive = surgePortion.clone();
		double[] bubblePortionNone = new double[520];
		long seed = 999L;

		StockPriceEngine.CandleResult bubble = engine.generateCandles(new Random(seed), scenario, company,
				zeroShocks, new StockPriceEngine.SurgeSchedule(surgePortion, bubblePortionActive));
		StockPriceEngine.CandleResult nonBubble = engine.generateCandles(new Random(seed), scenario, company,
				zeroShocks, new StockPriceEngine.SurgeSchedule(surgePortion, bubblePortionNone));

		double deltaWeek9 = deltaLogPrice(bubble, nonBubble, 8);
		double deltaWeek20 = deltaLogPrice(bubble, nonBubble, 19);
		double deltaWeek500 = deltaLogPrice(bubble, nonBubble, 499);

		// 윈도우가 끝나자마자(비거품 쪽만 급등분을 전부 유지하므로) 거품 쪽이 이미 뒤처지기 시작하고,
		// 시간이 지날수록 격차가 점점 벌어지다가, 충분히 지나면 격차가 거의 급등분 전체(-magnitude)에
		// 수렴한다 — 거품 쪽이 결국 급등분을 거의 다 반납한다는 뜻이다.
		assertThat(deltaWeek9).isNegative();
		assertThat(deltaWeek20).isLessThan(deltaWeek9);
		assertThat(deltaWeek500).isCloseTo(-magnitude, offset(0.02));
	}

	private double deltaLogPrice(StockPriceEngine.CandleResult bubble, StockPriceEngine.CandleResult nonBubble,
			int weekIndex) {
		long bubblePrice = bubble.candles().get(weekIndex).close();
		long nonBubblePrice = nonBubble.candles().get(weekIndex).close();
		return Math.log((double) bubblePrice) - Math.log((double) nonBubblePrice);
	}
}
