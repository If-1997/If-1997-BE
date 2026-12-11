package com.if1997.engine;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.random.RandomGenerator;

import org.springframework.stereotype.Component;

import com.if1997.contract.GameScriptGenerator;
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

/**
 * 모듈 5 주가 엔진. seed 하나로 시나리오와 10년치(520주) 주가 경로를 결정론적으로 만든다 (F5-1, F5-2).
 * Spring에 의존하지 않는 순수 알고리즘이라 서버 없이 단위 테스트로 검증할 수 있다.
 * 검증·재생성(F5-3)과 부도 판정(F5-4), 돌발 사건(P2), 문구 매칭은 이 클래스의 범위가 아니다.
 *
 * 주가 식 내부 계산은 double을 쓰고 최종 가격만 long으로 반올림한다 — AGENTS.md의
 * "비율은 BigDecimal" 규칙의 의도적 예외다. exp()·표준정규분포 샘플링은 BigDecimal로
 * 직접 구현해야 해서 비용이 크고, 저장되는 값(가격)은 그대로 long을 지킨다.
 */
@Component
public class StockPriceEngine implements GameScriptGenerator {

	private static final int YEARS = 10;
	private static final int WEEKS_PER_YEAR = 52;
	private static final int TOTAL_WEEKS = YEARS * WEEKS_PER_YEAR;
	private static final int NEWS_PER_YEAR = 2;
	private static final double RUMOR_GENUINE_PROBABILITY = 0.5;
	private static final int RUMOR_SHOCK_STRENGTH = 2;
	private static final double SHOCK_UNIT = 0.01;

	private final ScenarioConfig scenarioConfig;

	public StockPriceEngine() {
		this(new ScenarioConfig());
	}

	StockPriceEngine(ScenarioConfig scenarioConfig) {
		this.scenarioConfig = scenarioConfig;
	}

	@Override
	public GameScript generate(long seed, int seatCount) {
		RandomGenerator rng = new Random(seed);

		Scenario scenario = drawScenario(rng);
		Map<Company, double[]> shocks = emptyShocks();
		Map<Integer, List<NewsEvent>> news = new LinkedHashMap<>();
		Map<Integer, List<RumorEvent>> rumors = new LinkedHashMap<>();

		for (int year = 1; year <= YEARS; year++) {
			news.put(year, drawNews(rng, scenario, year, shocks));
			rumors.put(year, drawRumors(rng, seatCount, year, shocks));
		}

		Map<String, List<Candle>> candles = new LinkedHashMap<>();
		for (Company company : Company.values()) {
			candles.put(company.code(), generateCandles(rng, scenario, company, shocks.get(company)));
		}

		return new GameScript(scenario, candles, news, rumors);
	}

	private Scenario drawScenario(RandomGenerator rng) {
		CrisisSeverity crisis = CrisisSeverity.values()[rng.nextInt(CrisisSeverity.values().length)];
		RecoverySpeed recovery = RecoverySpeed.values()[rng.nextInt(RecoverySpeed.values().length)];
		BoomSector boomSector = BoomSector.values()[rng.nextInt(BoomSector.values().length)];
		return new Scenario(crisis, recovery, boomSector);
	}

	private Map<Company, double[]> emptyShocks() {
		Map<Company, double[]> shocks = new EnumMap<>(Company.class);
		for (Company company : Company.values()) {
			shocks.put(company, new double[TOTAL_WEEKS]);
		}
		return shocks;
	}

	private List<NewsEvent> drawNews(RandomGenerator rng, Scenario scenario, int year, Map<Company, double[]> shocks) {
		List<NewsEvent> yearNews = new ArrayList<>(NEWS_PER_YEAR);
		for (int i = 0; i < NEWS_PER_YEAR; i++) {
			NewsTarget target = NewsTarget.values()[rng.nextInt(NewsTarget.values().length)];
			Company company = target == NewsTarget.MARKET ? null : randomCompany(rng);
			String targetId = target == NewsTarget.MARKET ? null : company.code();
			Direction direction = inferDirection(rng, scenario, year, target, company);
			int strength = 1 + rng.nextInt(3);
			int localWeek = 1 + rng.nextInt(WEEKS_PER_YEAR);

			applyShock(shocks, target, company, direction, strength, year, localWeek);
			yearNews.add(new NewsEvent(target, targetId, direction, strength));
		}
		return yearNews;
	}

	private List<RumorEvent> drawRumors(RandomGenerator rng, int seatCount, int year, Map<Company, double[]> shocks) {
		List<RumorEvent> yearRumors = new ArrayList<>(seatCount);
		for (int seat = 0; seat < seatCount; seat++) {
			Company company = randomCompany(rng);
			Direction direction = rng.nextBoolean() ? Direction.UP : Direction.DOWN;
			boolean genuine = rng.nextDouble() < RUMOR_GENUINE_PROBABILITY;
			if (genuine) {
				int localWeek = 1 + rng.nextInt(WEEKS_PER_YEAR);
				applyShock(shocks, NewsTarget.COMPANY, company, direction, RUMOR_SHOCK_STRENGTH, year, localWeek);
			}
			yearRumors.add(new RumorEvent(company.code(), direction, genuine));
		}
		return yearRumors;
	}

	/** 뉴스가 사실로 보이도록, 그 해 실제 흐름의 방향에 맞춰 방향을 정한다 (PRD F6-2 "실제 흐름과 방향이 맞음"). */
	private Direction inferDirection(RandomGenerator rng, Scenario scenario, int year, NewsTarget target,
			Company company) {
		double drift = switch (target) {
			case MARKET -> scenarioConfig.marketGrowth(scenario, year);
			case SECTOR, COMPANY -> company.boomSector() == scenario.boomSector() ? 1.0 : -1.0;
		};
		if (drift == 0.0) {
			return rng.nextBoolean() ? Direction.UP : Direction.DOWN;
		}
		return drift > 0 ? Direction.UP : Direction.DOWN;
	}

	private void applyShock(Map<Company, double[]> shocks, NewsTarget target, Company company, Direction direction,
			int strength, int year, int localWeek) {
		double magnitude = (direction == Direction.UP ? 1 : -1) * strength * SHOCK_UNIT;
		int week = (year - 1) * WEEKS_PER_YEAR + localWeek;
		if (target == NewsTarget.MARKET) {
			for (Company c : Company.values()) {
				shocks.get(c)[week - 1] += magnitude;
			}
		} else {
			shocks.get(company)[week - 1] += magnitude;
		}
	}

	private Company randomCompany(RandomGenerator rng) {
		return Company.values()[rng.nextInt(Company.values().length)];
	}

	private List<Candle> generateCandles(RandomGenerator rng, Scenario scenario, Company company, double[] shocks) {
		List<Candle> weeks = new ArrayList<>(TOTAL_WEEKS);
		long price = company.basePrice();
		for (int week = 1; week <= TOTAL_WEEKS; week++) {
			int year = ((week - 1) / WEEKS_PER_YEAR) + 1;
			double m = scenarioConfig.marketGrowth(scenario, year);
			double f = scenarioConfig.fxChange(scenario, year);
			double boomBonus = company.boomSector() == scenario.boomSector()
					? scenarioConfig.boomBonus(scenario, year)
					: 0.0;
			double debtDrag = company.debtSensitivity() * Math.min(m, 0.0);
			double e = shocks[week - 1];
			double epsilon = rng.nextGaussian();

			double r = (m + company.exportRatio() * f + boomBonus + debtDrag) / WEEKS_PER_YEAR
					+ e
					+ company.volatility() * epsilon;

			long open = price;
			long close = Math.round(open * Math.exp(r));
			long high = Math.max(open, close);
			long low = Math.min(open, close);
			weeks.add(new Candle(week, open, high, low, close));
			price = close;
		}
		return weeks;
	}
}
