package com.if1997.engine;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.random.RandomGenerator;

import org.springframework.context.annotation.Profile;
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
 *
 * {@code spring.profiles.default=fake}라 아무 설정 없이 앱을 띄우면 fake 프로파일이 켜진다.
 * {@link com.if1997.contract.fake.FixedGameScriptGenerator}와 동시에 등록되면
 * {@code GameScriptGenerator} 빈이 2개가 돼 기동이 실패하므로, 이 구현은 fake가 아닐 때만 켠다.
 */
@Component
@Profile("!fake")
public class StockPriceEngine implements GameScriptGenerator {

	private static final int YEARS = 10;
	private static final int WEEKS_PER_YEAR = 52;
	private static final int TOTAL_WEEKS = YEARS * WEEKS_PER_YEAR;
	private static final int NEWS_PER_YEAR = 2;
	private static final double RUMOR_GENUINE_PROBABILITY = 0.5;
	private static final int RUMOR_SHOCK_STRENGTH = 2;
	private static final double SHOCK_UNIT = 0.01;
	/** 소문 전용 RNG를 시나리오·뉴스·캔들용 RNG와 분리하기 위한 고정 믹싱 상수 (골든비율 기반). */
	private static final long RUMOR_STREAM_SALT = 0x9E3779B97F4A7C15L;

	private final ScenarioConfig scenarioConfig;

	public StockPriceEngine() {
		this(new ScenarioConfig());
	}

	StockPriceEngine(ScenarioConfig scenarioConfig) {
		this.scenarioConfig = scenarioConfig;
	}

	@Override
	public GameScript generate(long seed, int seatCount) {
		// 시나리오·뉴스·캔들은 marketRng 하나로, 소문은 별도 rumorRng로 뽑는다. 소문 추첨 횟수는
		// seatCount에 따라 달라지므로, 같은 스트림을 공유하면 인원수가 다를 때 그 뒤에 오는 뉴스와
		// 가격까지 밀려서 달라진다. 스트림을 나누면 시나리오·뉴스는 인원수와 무관하게 항상 같아진다
		// (진짜 소문이 주는 가격 충격만큼은 인원수에 따라 여전히 달라질 수 있는데, 이건 의도된 설계다).
		RandomGenerator marketRng = new Random(seed);
		RandomGenerator rumorRng = new Random(seed ^ RUMOR_STREAM_SALT);

		Scenario scenario = drawScenario(marketRng);
		Map<Company, double[]> shocks = emptyShocks();
		Map<Integer, List<NewsEvent>> news = new LinkedHashMap<>();
		Map<Integer, List<RumorEvent>> rumors = new LinkedHashMap<>();

		for (int year = 1; year <= YEARS; year++) {
			news.put(year, drawNews(marketRng, scenario, year, shocks));
			rumors.put(year, drawRumors(rumorRng, seatCount, year, shocks));
		}

		Map<String, List<Candle>> candles = new LinkedHashMap<>();
		for (Company company : Company.values()) {
			candles.put(company.code(), generateCandles(marketRng, scenario, company, shocks.get(company)));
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
		// 용량 힌트 없이 생성한다 — seatCount가 0 이하면 루프가 그냥 안 돌아 빈 리스트가 되지만,
		// new ArrayList<>(seatCount)는 음수 용량에 IllegalArgumentException을 던진다.
		List<RumorEvent> yearRumors = new ArrayList<>();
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
			// StrictMath.exp는 JVM·플랫폼에 상관없이 같은 결과를 보장한다 (Math.exp는 최하위
			// 비트가 플랫폼마다 달라질 수 있어 "같은 seed, 다른 서버 → 다른 결과" 위험이 있다, S4).
			long close = Math.round(open * StrictMath.exp(r));
			long high = Math.max(open, close);
			long low = Math.min(open, close);
			weeks.add(new Candle(week, open, high, low, close));
			price = close;
		}
		return weeks;
	}
}
