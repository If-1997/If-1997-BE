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
 * 모듈 5 주가 엔진. seed 하나로 시나리오와 10년치(520주) 주가 경로를 결정론적으로 만든다
 * (F5-1, F5-2), 검증·재생성(F5-3)과 부도 판정(F5-4)도 한다.
 * Spring에 의존하지 않는 순수 알고리즘이라 서버 없이 단위 테스트로 검증할 수 있다.
 * 돌발 사건(P2)과 뉴스/소문 문구 매칭은 이 클래스의 범위가 아니다.
 *
 * 주가 식 내부 계산은 double을 쓰고 최종 가격만 long으로 반올림한다 — AGENTS.md의
 * "비율은 BigDecimal" 규칙의 의도적 예외다. exp()·표준정규분포 샘플링은 BigDecimal로
 * 직접 구현해야 해서 비용이 크고, 저장되는 값(가격)은 그대로 long을 지킨다.
 *
 * {@code spring.profiles.default=fake}라 아무 설정 없이 앱을 띄우면 fake 프로파일이 켜진다.
 * {@link com.if1997.contract.fake.FixedGameScriptGenerator}와 동시에 등록되면
 * {@code GameScriptGenerator} 빈이 2개가 돼 기동이 실패하므로, 이 구현은 fake가 아닐 때만 켠다.
 *
 * 검증(F5-3)·부도 판정(F5-4)·변동폭 상한(S10)도 여기서 한다. {@link #generate}는 먼저
 * {@link #generateOnce}로 한 번 만들고, {@link ScenarioValidator}로 검증해 실패하면 seed+1로
 * 다시 만든다 — 호출하는 쪽은 재시도를 모른다.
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
	/** enum.values()는 호출마다 배열을 복제하므로, 핫 패스에서 반복 호출하지 않도록 한 번만 캐싱한다. */
	private static final Company[] COMPANIES = Company.values();
	private static final BoomSector[] BOOM_SECTORS = BoomSector.values();

	/**
	 * company.volatility()는 연 단위 변동성이라, 주 단위 표준편차로 쓰려면 √52로 나눠야 한다
	 * (리뷰에서 지적됨 — 그대로 쓰면 연 환산 변동성이 58~159%가 돼 ±10% 캡에 21~65%가 걸렸다).
	 */
	private static final double WEEKLY_VOLATILITY_SCALE = 1.0 / StrictMath.sqrt(WEEKS_PER_YEAR);

	/**
	 * 부도 기준선(기준가의 15%)과 주당 변동폭 상한·하한(±30%)은 Python으로 현재 공식을 재현해
	 * 18가지 시나리오 전부를 시뮬레이션해 고른 값이다 (PR 설명 참고). 원래 1%/±10%는 변동성을
	 * 연 단위 값을 주 단위로 잘못 써서(위 WEEKLY_VOLATILITY_SCALE 버그) 나온 과도한 부도율을
	 * 억지로 억누른 값이라 버그를 고치면서 폐기했다 — 교정된 변동성으로는 1%/±10%에서 부도가
	 * 거의 0%로 사라져 버린다. 15%/±30%에서는 최악 시나리오 기준 부도 1개 이상 확률이 32%,
	 * 2개 이상은 2%로 나온다. ±30%는 교정된 변동성 기준 평소엔 거의 걸리지 않고(가장 변동성이
	 * 큰 회사도 주당 자연 변동폭이 약 3%대), 충격이 여러 개 겹치는 극단적인 주에만 작동하는
	 * 안전장치(S10)다. 플레이테스트 후 조정 가능한 placeholder다.
	 */
	private static final double DEFAULT_FLOOR_RATIO = 0.15;
	private static final double MAX_WEEKLY_SWING = 0.30;
	private static final double MAX_LOG_RETURN = StrictMath.log(1 + MAX_WEEKLY_SWING);
	private static final double MIN_LOG_RETURN = StrictMath.log(1 - MAX_WEEKLY_SWING);
	/**
	 * 뉴스 방향이 드리프트 부호(거시 성장률, 뜨는 업종 일치 여부)로 결정될 때 그 예상과 반대로
	 * 나올 확률. 이게 0이면(원래 값) 한 판의 "크게 뜨는 업종"이 아닌 회사·업종은 10년 내내 단
	 * 한 번도 호재를 못 받는다 — 방향에 무작위성이 전혀 없기 때문이다. 로컬 시뮬레이션으로 직접
	 * 플레이해보고 발견함(이슈 #60). 플레이테스트 후 조정 가능한 placeholder다.
	 */
	private static final double NEWS_SURPRISE_PROBABILITY = 0.2;
	/**
	 * 검증 실패는 소문 방향 충돌 규칙(약 70%, 4인 기준, 변동성 스케일과 무관)이 지배적이고,
	 * 회복·부도개수 규칙은 변동성 수정 후 거의 걸리지 않아(회복은 거의 항상 통과, 부도 2개
	 * 이상은 최악 2%) 기대 재시도 횟수는 여전히 3~4회 수준이다 — 100이면 압도적으로 여유 있다.
	 */
	private static final int MAX_GENERATION_ATTEMPTS = 100;

	private final ScenarioConfig scenarioConfig;
	private final ScenarioValidator scenarioValidator;

	public StockPriceEngine() {
		this(new ScenarioConfig(), new ScenarioValidator());
	}

	StockPriceEngine(ScenarioConfig scenarioConfig) {
		this(scenarioConfig, new ScenarioValidator());
	}

	StockPriceEngine(ScenarioConfig scenarioConfig, ScenarioValidator scenarioValidator) {
		this.scenarioConfig = scenarioConfig;
		this.scenarioValidator = scenarioValidator;
	}

	@Override
	public GameScript generate(long seed, int seatCount) {
		List<String> lastViolations = List.of();
		for (int attempt = 0; attempt < MAX_GENERATION_ATTEMPTS; attempt++) {
			GameScript candidate = generateOnce(seed + attempt, seatCount);
			List<String> violations = scenarioValidator.validate(candidate);
			if (violations.isEmpty()) {
				return candidate;
			}
			lastViolations = violations;
		}
		throw new IllegalStateException(
				"seed %d~%d 범위에서 %d번 재시도해도 유효한 시나리오를 만들지 못했습니다. 마지막 시도 위반 항목: %s"
						.formatted(seed, seed + MAX_GENERATION_ATTEMPTS - 1, MAX_GENERATION_ATTEMPTS, lastViolations));
	}

	private GameScript generateOnce(long seed, int seatCount) {
		// 시나리오·뉴스·캔들은 marketRng 하나로, 소문은 별도 rumorRng로 뽑는다. 소문 추첨 횟수는
		// seatCount에 따라 달라지므로, 같은 스트림을 공유하면 인원수가 다를 때 그 뒤에 오는 뉴스와
		// 가격까지 밀려서 달라진다. 스트림을 나누면 "같은 attemptSeed 하나"에 대해서는 시나리오·
		// 뉴스가 인원수와 무관하게 항상 같아진다 (진짜 소문이 주는 가격 충격만큼은 인원수에 따라
		// 여전히 달라질 수 있는데, 이건 의도된 설계다).
		//
		// 주의: generate()의 seed+1 재시도 때문에 이 보장은 generateOnce 한 번에 대해서만
		// 성립하고, generate() 전체로는 100% 성립하지 않는다 — 캔들이 소문 충격을 받아 이미
		// seatCount에 따라 달라질 수 있으므로, ScenarioValidator의 검증 통과 여부(특히 소문
		// 방향 일관성 규칙)도 seatCount에 따라 달라질 수 있고, 그러면 최종적으로 쓰이는
		// attemptSeed 자체가 seatCount마다 달라져 시나리오·뉴스까지 갈라질 수 있다. 드물게만
		// 일어나는 경우이긴 하나, 이 트레이드오프를 받아들일지는 기획자 확인이 필요하다
		// (PR 설명 참고).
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
		Map<String, Integer> defaults = new LinkedHashMap<>();
		for (Company company : COMPANIES) {
			CandleResult result = generateCandles(marketRng, scenario, company, shocks.get(company));
			candles.put(company.code(), result.candles());
			if (result.defaultWeek() != null) {
				defaults.put(company.code(), result.defaultWeek());
			}
		}

		return new GameScript(scenario, candles, news, rumors, defaults);
	}

	private Scenario drawScenario(RandomGenerator rng) {
		CrisisSeverity crisis = CrisisSeverity.values()[rng.nextInt(CrisisSeverity.values().length)];
		RecoverySpeed recovery = RecoverySpeed.values()[rng.nextInt(RecoverySpeed.values().length)];
		BoomSector boomSector = BOOM_SECTORS[rng.nextInt(BOOM_SECTORS.length)];
		return new Scenario(crisis, recovery, boomSector);
	}

	/**
	 * 회사마다 연 단위(10칸) 누적 충격 배열을 만든다. 패키지 전용 — 테스트에서 배열 길이가
	 * 주 단위(520)가 아니라 연 단위(10)로 바뀌었음을 직접 확인한다.
	 */
	Map<Company, double[]> emptyShocks() {
		Map<Company, double[]> shocks = new EnumMap<>(Company.class);
		for (Company company : COMPANIES) {
			shocks.put(company, new double[YEARS]);
		}
		return shocks;
	}

	/**
	 * target별로 영향받는 회사와 targetId (PRD "대상(시장, 업종 3개, 회사 6개)", "산업 상황:
	 * 같은 업종의 기업(모두)"): MARKET은 전체 회사, SECTOR는 뜨는 업종(BoomSector)이 같은 회사
	 * 전부(여러 개일 수 있음), COMPANY는 회사 1개만 영향을 받는다.
	 */
	private record NewsEffect(String targetId, Direction direction, List<Company> affected) {
	}

	/**
	 * 뉴스 2개를 뽑는다. {@code newsEffectFor}가 switch 식(expression)이라 NewsTarget에
	 * 값이 추가되면 이 메서드가 컴파일되지 않는다 — switch 문(statement)과 달리 식은 전수
	 * 커버를 컴파일 타임에 강제한다.
	 */
	private List<NewsEvent> drawNews(RandomGenerator rng, Scenario scenario, int year, Map<Company, double[]> shocks) {
		List<NewsEvent> yearNews = new ArrayList<>(NEWS_PER_YEAR);
		for (int i = 0; i < NEWS_PER_YEAR; i++) {
			NewsTarget target = NewsTarget.values()[rng.nextInt(NewsTarget.values().length)];
			int strength = 1 + rng.nextInt(3);

			NewsEffect effect = newsEffectFor(rng, target, scenario, year);
			applyShock(shocks, effect.affected(), effect.direction(), strength, year);
			yearNews.add(new NewsEvent(target, effect.targetId(), effect.direction(), strength));
		}
		return yearNews;
	}

	private NewsEffect newsEffectFor(RandomGenerator rng, NewsTarget target, Scenario scenario, int year) {
		return switch (target) {
			case MARKET -> new NewsEffect(
					null,
					directionFor(rng, scenarioConfig.marketGrowth(scenario, year)),
					List.of(COMPANIES));
			case SECTOR -> {
				BoomSector boomSector = BOOM_SECTORS[rng.nextInt(BOOM_SECTORS.length)];
				yield new NewsEffect(
						boomSector.name(),
						directionFor(rng, boomSector == scenario.boomSector() ? 1.0 : -1.0),
						companiesInBoomSector(boomSector));
			}
			case COMPANY -> {
				Company company = randomCompany(rng);
				yield new NewsEffect(
						company.code(),
						directionFor(rng, company.boomSector() == scenario.boomSector() ? 1.0 : -1.0),
						List.of(company));
			}
		};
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
				applyShock(shocks, List.of(company), direction, RUMOR_SHOCK_STRENGTH, year);
			}
			yearRumors.add(new RumorEvent(company.code(), direction, genuine));
		}
		return yearRumors;
	}

	/**
	 * drift가 0보다 크면 UP, 작으면 DOWN이 "예상" 방향이다. 정확히 0이면(예: 위기 WEAK+회복
	 * SLOW+4년차처럼 거시 경로가 정확히 균형점을 지나는 경우) 동전 던지기로 정한다 — 방향을 정할
	 * 근거가 없기 때문이다. 드리프트가 있을 때도 {@link #NEWS_SURPRISE_PROBABILITY} 확률로 예상과
	 * 반대 방향을 내보낸다 — 아니면 크게 뜨는 업종이 아닌 회사·업종은 10년 내내 호재를 한 번도
	 * 못 받는다(이슈 #60). {@link #applyShock}도 이 반환값을 그대로 받으므로, 가끔 나오는 반대
	 * 방향 뉴스도 헤드라인과 실제 가격 움직임이 항상 일치한다. 패키지 전용 — 테스트에서 예상과
	 * 반대 방향이 실제로 나오는지, drift==0일 때 동전 던지기가 유지되는지 직접 확인한다.
	 */
	Direction directionFor(RandomGenerator rng, double drift) {
		if (drift == 0.0) {
			return rng.nextBoolean() ? Direction.UP : Direction.DOWN;
		}
		Direction expected = drift > 0 ? Direction.UP : Direction.DOWN;
		if (rng.nextDouble() < NEWS_SURPRISE_PROBABILITY) {
			return expected == Direction.UP ? Direction.DOWN : Direction.UP;
		}
		return expected;
	}

	/**
	 * 뉴스·소문 충격을 특정 주가 아니라 그 회사의 그 해 누적치에 더한다. {@link #generateCandles}가
	 * 이 연간 누적치를 52로 나눠 매주 고르게 반영한다(PRD "주가 식"의 e_{c,y}, 거시 요인과 같은
	 * "연간 값 ÷ 52" 방식). 패키지 전용 — 테스트에서 같은 해 누적과 다른 해 독립을 직접 확인한다.
	 */
	void applyShock(Map<Company, double[]> shocks, List<Company> affected, Direction direction,
			int strength, int year) {
		double magnitude = (direction == Direction.UP ? 1 : -1) * strength * SHOCK_UNIT;
		for (Company company : affected) {
			shocks.get(company)[year - 1] += magnitude;
		}
	}

	private Company randomCompany(RandomGenerator rng) {
		return COMPANIES[rng.nextInt(COMPANIES.length)];
	}

	/** 뜨는 업종(BoomSector)이 같은 회사 전부. 패키지 전용 — 테스트에서 그룹 크기를 직접 확인한다. */
	List<Company> companiesInBoomSector(BoomSector boomSector) {
		List<Company> result = new ArrayList<>();
		for (Company company : COMPANIES) {
			if (company.boomSector() == boomSector) {
				result.add(company);
			}
		}
		return List.copyOf(result);
	}

	/** company.volatility()(연 단위)를 주 단위 표준편차로 환산한다. 패키지 전용 — 테스트에서 이 환산 자체를 직접 확인한다. */
	double weeklyVolatility(Company company) {
		return company.volatility() * WEEKLY_VOLATILITY_SCALE;
	}

	/**
	 * 부도 기준선. 최소 1원을 보장한다 — 기준가가 아주 낮으면(현재 6개 회사엔 없지만 placeholder라
	 * 나중에 바뀔 수 있음) {@code Math.round(basePrice * DEFAULT_FLOOR_RATIO)}가 0이 될 수 있는데,
	 * 기준선이 0이면 가격이 양수인 한 변동폭 캡(±30%)에 걸려 부도 분기(cappedClose <= floor)에
	 * 영원히 못 들어간다 — 그 회사는 구조적으로 절대 부도가 안 남는다
	 * (리뷰에서 지적됨). 패키지 전용 — 테스트에서 이 보장을 직접 확인한다.
	 */
	long defaultFloor(long basePrice) {
		return Math.max(1L, Math.round(basePrice * DEFAULT_FLOOR_RATIO));
	}

	/** 패키지 전용 — 테스트에서 {@link #generateCandles}를 직접 호출해 결과를 들여다본다. */
	record CandleResult(List<Candle> candles, Integer defaultWeek) {
	}

	/**
	 * 변동폭 캡(S10)을 먼저 적용해 그 주의 "정상" 종가를 구하고, 그 값이 부도 기준선({@link
	 * #defaultFloor}, 항상 1원 이상) 이하일 때만 부도로 덮어쓴다 — 변동폭 캡과 부도 예외가
	 * 섞이지 않는다. 기준선이 항상 1원 이상이므로, 종가가 정확히 0이 되는 경우는 항상 이
	 * 부도 분기를 거친다 (반올림만으로 우연히 0이 되는 경우는 없다).
	 * 부도 이후에도 매주 {@code rng.nextGaussian()}은 계속 뽑고 버린다 — 회사마다 순서대로
	 * 같은 RNG를 공유하므로, 부도 시점에 따라 뽑는 횟수가 달라지면 다음 회사의 스트림 위치가
	 * 밀려 "A가 언제 부도났는지가 B의 결과에 영향을 주는" 우연한 결합이 생기기 때문이다.
	 * 패키지 전용 — 테스트에서 연간 충격이 52주에 고르게 나뉘어 반영되는지 직접 확인한다.
	 */
	CandleResult generateCandles(RandomGenerator rng, Scenario scenario, Company company, double[] shocks) {
		List<Candle> weeks = new ArrayList<>(TOTAL_WEEKS);
		long price = company.basePrice();
		long floor = defaultFloor(company.basePrice());
		boolean defaulted = false;
		Integer defaultWeek = null;

		for (int week = 1; week <= TOTAL_WEEKS; week++) {
			double epsilon = rng.nextGaussian();
			long open = price;
			long close;

			if (defaulted) {
				close = 0L;
			} else {
				int year = ((week - 1) / WEEKS_PER_YEAR) + 1;
				double m = scenarioConfig.marketGrowth(scenario, year);
				double f = scenarioConfig.fxChange(scenario, year);
				double boomBonus = company.boomSector() == scenario.boomSector()
						? scenarioConfig.boomBonus(scenario, year)
						: 0.0;
				double debtDrag = company.debtSensitivity() * Math.min(m, 0.0);
				double e = shocks[year - 1] / WEEKS_PER_YEAR;

				double r = (m + company.exportRatio() * f + boomBonus + debtDrag) / WEEKS_PER_YEAR
						+ e
						+ weeklyVolatility(company) * epsilon;
				double cappedR = Math.max(MIN_LOG_RETURN, Math.min(MAX_LOG_RETURN, r));

				// StrictMath.exp는 JVM·플랫폼에 상관없이 같은 결과를 보장한다 (Math.exp는 최하위
				// 비트가 플랫폼마다 달라질 수 있어 "같은 seed, 다른 서버 → 다른 결과" 위험이 있다, S4).
				long cappedClose = Math.round(open * StrictMath.exp(cappedR));
				if (cappedClose <= floor) {
					close = 0L;
					defaulted = true;
					defaultWeek = week;
				} else {
					close = cappedClose;
				}
			}

			long high = Math.max(open, close);
			long low = Math.min(open, close);
			weeks.add(new Candle(week, open, high, low, close));
			price = close;
		}
		return new CandleResult(weeks, defaultWeek);
	}
}
