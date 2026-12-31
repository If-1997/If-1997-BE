package com.if1997.domain.engine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.random.RandomGenerator;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.game.GameScriptGenerator;
import com.if1997.contract.model.BoomSector;
import com.if1997.contract.model.Candle;
import com.if1997.contract.model.CrisisSeverity;
import com.if1997.contract.model.Direction;
import com.if1997.contract.model.GameRules;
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
 * 돌발 급등·급락은 가격 반영까지만 하고, 그걸 알리는 이벤트·힌트(F6-7, 모듈 6)와 뉴스/소문
 * 문구 매칭은 이 클래스의 범위가 아니다.
 *
 * 주가 식 내부 계산은 double을 쓰고 최종 가격만 long으로 반올림한다 — AGENTS.md의
 * "비율은 BigDecimal" 규칙의 의도적 예외다. exp()·표준정규분포 샘플링은 BigDecimal로
 * 직접 구현해야 해서 비용이 크고, 저장되는 값(가격)은 그대로 long을 지킨다.
 *
 * 항상 켜지는 진짜 구현이다. 테스트에서 쓰는 가짜(FixedGameScriptGenerator)는 src/test에만 있고 빈이 아니다.
 *
 * 검증(F5-3)·부도 판정(F5-4)·변동폭 상한(S10)도 여기서 한다. {@link #generate}는 먼저
 * {@link #generateOnce}로 한 번 만들고, {@link ScenarioValidator}로 검증해 실패하면 seed+1로
 * 다시 만든다 — 호출하는 쪽은 재시도를 모른다.
 */
@Component
public class StockPriceEngine implements GameScriptGenerator {

	private static final int YEARS = GameRules.TURNS;
	private static final int WEEKS_PER_YEAR = GameRules.WEEKS_PER_TURN;
	private static final int TOTAL_WEEKS = YEARS * WEEKS_PER_YEAR;
	/** 이슈 #99에서 2→3으로 늘렸다. */
	private static final int NEWS_PER_YEAR = 3;
	/** 소문 전용 RNG를 시나리오·뉴스·캔들용 RNG와 분리하기 위한 고정 믹싱 상수 (골든비율 기반). */
	private static final long RUMOR_STREAM_SALT = 0x9E3779B97F4A7C15L;
	/** 돌발 급등 전용 RNG를 또 분리하기 위한 상수 (RUMOR_STREAM_SALT와 다른 해시 믹싱 상수 계열). */
	private static final long SURGE_STREAM_SALT = 0xBF58476D1CE4E5B9L;
	/** 돌발 급락(신규, 이슈 #99) 전용 RNG 분리 상수. */
	private static final long CRASH_STREAM_SALT = 0x94D049BB133111EBL;
	/** 회사별 매 판 랜덤 변동성(신규, 이슈 #99) 추첨 전용 RNG 분리 상수. */
	private static final long VOLATILITY_STREAM_SALT = 0xFF51AFD7ED558CCDL;
	/** enum.values()는 호출마다 배열을 복제하므로, 핫 패스에서 반복 호출하지 않도록 한 번만 캐싱한다. */
	private static final Company[] COMPANIES = Company.values();
	private static final BoomSector[] BOOM_SECTORS = BoomSector.values();

	private static final double WEEKLY_VOLATILITY_SCALE = 1.0 / StrictMath.sqrt(WEEKS_PER_YEAR);
	/**
	 * 회사별 변동성 σ_c는 이슈 #99부터 고정값이 아니다 — 이 범위 안에서 회사마다 독립적으로
	 * 매 판 한 번씩 뽑히고, 그 판(10턴) 동안 유지된다({@link #generateOnce} 참고). 연 단위 값이라
	 * {@link #weeklyVolatility}에서 주 단위로 환산해 쓴다.
	 */
	private static final double VOLATILITY_MIN = 0.25;
	private static final double VOLATILITY_MAX = 0.45;
	private static final double VOLATILITY_RANGE = VOLATILITY_MAX - VOLATILITY_MIN;

	/**
	 * 부도 기준선(기준가의 10%)은 이슈 #81(뉴스·소문 강화 + 돌발 급등 추가) 밸런스 패치에서
	 * 15%에서 다시 낮췄다 — 뉴스·소문·돌발 급등 충격이 전반적으로 커진 만큼 기준선도 같이
	 * 재조정해야 해서, 이번 패치에 포함된 Python 시뮬레이션으로 같이 정했다. 4인 기준 5,000판
	 * 이전 6종목 구성의 실측 결과 한 턴 등락률 5/95퍼센타일 -36.0%/+69.4%, 10년 뒤 6개 균등분산 보유 최종 배율
	 * 중앙값 1.77배, 원금 미만 15.98%, 부도 1개 이상 3.40%, 생성 실패 0건으로 시뮬레이션
	 * 목표치와 거의 일치했다(PR 설명 참고). 주당 변동폭 상한·하한(±30%)은 이슈 #99(2차 밸런스
	 * 패치, 회사 9개·변동성 상승·돌발 급락 추가)에서도 그대로 유지했다 — 평소엔 거의 걸리지
	 * 않고, 충격이 여러 개 겹치는 극단적인 주에만 작동하는 안전장치(S10)다. 둘 다 플레이테스트
	 * 후 다시 조정 가능한 placeholder다.
	 */
	private static final double DEFAULT_FLOOR_RATIO = 0.10;
	private static final double MAX_WEEKLY_SWING = 0.30;
	private static final double MAX_LOG_RETURN = StrictMath.log(1 + MAX_WEEKLY_SWING);
	private static final double MIN_LOG_RETURN = StrictMath.log(1 - MAX_WEEKLY_SWING);
	/**
	 * 검증 실패의 지배적 원인이던 "소문 방향 충돌" 규칙은 이슈 #81에서 삭제했다 —
	 * {@link #drawRumors}가 충돌을 그 자리에서 해소해 구조적으로 위반이 생길 수 없기 때문이다.
	 * 남은 검증 규칙(회복·부도개수)은 원래도 거의 걸리지 않아, 실측(seed 2,000개 기준) 평균
	 * 재시도 횟수가 1.005회·최댓값 2회로 사실상 거의 항상 첫 시도에 통과했다(이슈 #81 기준).
	 * 이슈 #99(변동성 상승·돌발 급락 추가·부도 허용 2개)로 다시 실측(seed 5,000개 기준)한
	 * 결과 평균 재시도 횟수 1.116회·최댓값 5회로, 여전히 100번 중 극히 일부만 쓴다.
	 */
	private static final int MAX_GENERATION_ATTEMPTS = 100;

	/** 뉴스·소문 충격을 나눠 반영하는 기간(주). */
	private static final int SHOCK_DURATION_WEEKS = 4;
	/**
	 * 뉴스 strength(1~3)는 NewsTemplate 매칭용으로만 쓰이고(S2 — 실제 충격 크기는 미래정보),
	 * 실제로 가격에 반영되는 로그수익률 크기는 strength별 확률표에서 별도로 뽑는다. 인덱스는
	 * {@link #NEWS_MAGNITUDES}와 짝을 맞춘다(0.03/0.10/0.40). 이슈 #81에서 Python 시뮬레이션으로
	 * 정한 값이라 임의로 바꾸지 않는다.
	 */
	private static final double[] NEWS_MAGNITUDES = {0.03, 0.10, 0.40};
	private static final double[][] NEWS_MAGNITUDE_PROBABILITIES = {
			{0.75, 0.22, 0.03}, // strength 1
			{0.50, 0.38, 0.12}, // strength 2
			{0.30, 0.45, 0.25}, // strength 3
	};

	private static final double RUMOR_HIT_PROBABILITY = 0.75;
	private static final double RUMOR_HIT_LOG_RETURN = StrictMath.log(1.10);
	/**
	 * 이미 음수라 "적중 실패 시 반대 방향"이 부호 계산만으로 자동 성립한다 — 신호가
	 * {@code directionSign * (genuine ? RUMOR_HIT_LOG_RETURN : RUMOR_MISS_LOG_RETURN)}이므로,
	 * UP 예측이 틀리면 {@code +1 * (음수)} = 하락, DOWN 예측이 틀리면 {@code -1 * (음수)} = 상승이 된다.
	 */
	private static final double RUMOR_MISS_LOG_RETURN = StrictMath.log(0.85);
	/** 부동소수 오차로 생기는 미세한 0 근처 값까지 "정확히 0"(동전 던지기 대상)으로 본다. */
	private static final double DRIFT_ZERO_EPSILON = 1e-12;

	/** 돌발 급등·급락(이슈 #81/#99)의 반영 기간(주) — 고정 8주였던 걸 이슈 #99에서 매 발동마다 4~8주 랜덤으로 바꿨다. */
	private static final int SPIKE_DURATION_MIN_WEEKS = 4;
	private static final int SPIKE_DURATION_MAX_WEEKS = 8;
	/** 이슈 #99에서 일반 2%→4%, 호황 5%→8%로 올렸다. */
	private static final double SURGE_PROBABILITY_NORMAL = 0.04;
	private static final double SURGE_PROBABILITY_BOOM = 0.08;
	/** 이슈 #99에서 "+42~123%"(0.35~0.80)에서 "+50~150%"로 올렸다. */
	private static final double SURGE_MIN_LOG_RETURN = StrictMath.log(1.5);
	private static final double SURGE_MAX_LOG_RETURN = StrictMath.log(2.5);
	private static final double SURGE_LOG_RETURN_RANGE = SURGE_MAX_LOG_RETURN - SURGE_MIN_LOG_RETURN;
	private static final double SURGE_BUBBLE_PROBABILITY_BOOM = 0.4;
	private static final double SURGE_BUBBLE_PROBABILITY_NORMAL = 0.7;
	/**
	 * 돌발 급락(신규, 이슈 #99). 발동확률은 급등과 반대 방향 — 호황 기업이 더 안정적이라는
	 * 의도로 호황 1%·일반 4%로 뒀다(급등은 호황이 더 잦았던 것과 거울 관계). 거품확률은 급등과
	 * 같은 값({@link #SURGE_BUBBLE_PROBABILITY_BOOM}/{@link #SURGE_BUBBLE_PROBABILITY_NORMAL})을
	 * 그대로 재사용한다 — "급등과 비슷하게"라는 요구를 그대로 따른 것이라, 다르게 두고 싶으면
	 * 별도로 분리하면 된다.
	 */
	private static final double CRASH_PROBABILITY_NORMAL = 0.04;
	private static final double CRASH_PROBABILITY_BOOM = 0.01;
	/** "-25%~-55%"에 대응하는 로그수익률. 둘 다 음수이고 UPPER가 LOWER보다 0에 더 가깝다(하락폭이 더 작음). */
	private static final double CRASH_LOWER_LOG_RETURN = StrictMath.log(0.45);
	private static final double CRASH_UPPER_LOG_RETURN = StrictMath.log(0.75);
	private static final double CRASH_LOG_RETURN_RANGE = CRASH_UPPER_LOG_RETURN - CRASH_LOWER_LOG_RETURN;
	/** 거품이 꺼지는 속도 — 매주 gap의 이 비율만큼이 가격에서 빠지고 gap 자체도 그만큼 줄어든다. 급등·급락 공용. */
	private static final double SPIKE_DECAY_RATE = 1 - StrictMath.exp(-1.0 / 39.0);

	private final ScenarioConfig scenarioConfig;
	private final ScenarioValidator scenarioValidator;
	private final MeterRegistry registry;

	/** 테스트에서 지표 없이 바로 쓸 때. */
	public StockPriceEngine() {
		this(new ScenarioConfig(), new ScenarioValidator(), new SimpleMeterRegistry());
	}

	@Autowired
	public StockPriceEngine(MeterRegistry registry) {
		this(new ScenarioConfig(), new ScenarioValidator(), registry);
	}

	StockPriceEngine(ScenarioConfig scenarioConfig) {
		this(scenarioConfig, new ScenarioValidator(), new SimpleMeterRegistry());
	}

	StockPriceEngine(ScenarioConfig scenarioConfig, ScenarioValidator scenarioValidator) {
		this(scenarioConfig, scenarioValidator, new SimpleMeterRegistry());
	}

	StockPriceEngine(ScenarioConfig scenarioConfig, ScenarioValidator scenarioValidator, MeterRegistry registry) {
		this.scenarioConfig = scenarioConfig;
		this.scenarioValidator = scenarioValidator;
		this.registry = registry;
		// 0으로 미리 등록해 둔다 — 안 그러면 첫 발생이 Prometheus increase()에 안 잡힌다(AI 리뷰 지적).
		registry.counter("stock_engine.generation.exhausted");
	}

	/**
	 * 재시도 횟수·완전 실패를 지표로 남긴다(모듈 15, 이슈 #106) — 밸런스 패치가 재시도율을 얼마나
	 * 올리는지 운영 중에 바로 보려는 것. 실측 결과는 위 MAX_GENERATION_ATTEMPTS 주석 참고.
	 */
	@Override
	public GameScript generate(long seed, int seatCount) {
		List<String> lastViolations = List.of();
		for (int attempt = 0; attempt < MAX_GENERATION_ATTEMPTS; attempt++) {
			GameScript candidate = generateOnce(seed + attempt, seatCount);
			List<String> violations = scenarioValidator.validate(candidate);
			if (violations.isEmpty()) {
				registry.summary("stock_engine.generation.attempts").record(attempt + 1);
				return candidate;
			}
			lastViolations = violations;
		}
		registry.counter("stock_engine.generation.exhausted").increment();
		throw new IllegalStateException(
				"seed %d~%d 범위에서 %d번 재시도해도 유효한 시나리오를 만들지 못했습니다. 마지막 시도 위반 항목: %s"
						.formatted(seed, seed + MAX_GENERATION_ATTEMPTS - 1, MAX_GENERATION_ATTEMPTS, lastViolations));
	}

	private GameScript generateOnce(long seed, int seatCount) {
		// 시나리오·뉴스·캔들은 marketRng 하나로, 소문은 별도 rumorRng로, 돌발 급등·급락·변동성
		// 추첨은 각자 또 다른 전용 RNG로 뽑는다. 소문 추첨 횟수는 seatCount에 따라 달라지므로,
		// 같은 스트림을 공유하면 인원수가 다를 때 그 뒤에 오는 뉴스와 가격까지 밀려서 달라진다.
		// 스트림을 나누면 "같은 attemptSeed 하나"에 대해서는 시나리오·뉴스가 인원수와 무관하게
		// 항상 같아진다(진짜 소문이 주는 가격 충격만큼은 인원수에 따라 여전히 달라질 수 있는데,
		// 이건 의도된 설계다).
		//
		// 주의: generate()의 seed+1 재시도 때문에 이 보장은 generateOnce 한 번에 대해서만
		// 성립하고, generate() 전체로는 100% 성립하지 않는다 — 캔들이 소문 충격을 받아 이미
		// seatCount에 따라 달라질 수 있으므로, ScenarioValidator의 검증 통과 여부도 seatCount에
		// 따라 달라질 수 있고, 그러면 최종적으로 쓰이는 attemptSeed 자체가 seatCount마다
		// 달라져 시나리오·뉴스까지 갈라질 수 있다. 드물게만 일어나는 경우이긴 하나, 이
		// 트레이드오프를 받아들일지는 기획자 확인이 필요하다 (PR 설명 참고).
		RandomGenerator marketRng = new Random(seed);
		RandomGenerator rumorRng = new Random(seed ^ RUMOR_STREAM_SALT);
		RandomGenerator surgeRng = new Random(seed ^ SURGE_STREAM_SALT);
		RandomGenerator crashRng = new Random(seed ^ CRASH_STREAM_SALT);
		RandomGenerator volatilityRng = new Random(seed ^ VOLATILITY_STREAM_SALT);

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
			EventSchedule surge = drawSurges(surgeRng, scenario, company);
			EventSchedule crash = drawCrashes(crashRng, scenario, company);
			double volatility = drawVolatility(volatilityRng);
			CandleResult result = generateCandles(marketRng, scenario, company, shocks.get(company), surge, crash,
					volatility);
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
	 * 회사마다 주 단위(520칸) 누적 충격 배열을 만든다. 뉴스·소문 충격은 연 단위로 뭉쳐서
	 * 나중에 52로 나누는 게 아니라, 각 사건이 자기 반영 기간(4주)에 해당하는 주차에만 직접
	 * 쪼개 더해진다 ({@link #applyWeeklyShock} 참고). 패키지 전용 — 테스트에서 배열 길이가
	 * 520(주 단위)임을 직접 확인한다.
	 */
	Map<Company, double[]> emptyShocks() {
		Map<Company, double[]> shocks = new EnumMap<>(Company.class);
		for (Company company : COMPANIES) {
			shocks.put(company, new double[TOTAL_WEEKS]);
		}
		return shocks;
	}

	/**
	 * 그 해의 거시 요인만으로 정해지는 회사의 방향성(우연·뉴스·소문 제외) — 주가 식의
	 * {@code (m_y + x_c*f_y + s_{k(c),y} + d_c*min(m_y,0))} 항과 완전히 같다. {@link #generateCandles}와
	 * {@link #newsEffectFor}(SECTOR·COMPANY)가 이 메서드를 공유해서, 뉴스 방향을 정하는 식과
	 * 실제 가격을 움직이는 식이 서로 다른 곳에 따로 생기지 않게 한다 — 전에는 SECTOR·COMPANY
	 * 뉴스 방향이 "뜨는 업종과 일치하면 항상 UP"이라는 고정값이라, 뉴스만 보고 그 해의 뜨는
	 * 업종을 추론할 수 있었다(기획 의도상 경제 유형은 게임 종료 후에만 공개돼야 함) — 이슈
	 * #81에서 실제 거시 방향(불황인 해엔 뜨는 업종이어도 DOWN이 나올 수 있음)으로 바꿨다.
	 * 패키지 전용 — 테스트에서 generateCandles의 r 계산과 값이 같은지 직접 확인한다.
	 */
	double macroDrift(Scenario scenario, Company company, int year) {
		double m = scenarioConfig.marketGrowth(scenario, year);
		double f = scenarioConfig.fxChange(scenario, year);
		double boomBonus = company.boomSector() == scenario.boomSector()
				? scenarioConfig.boomBonus(scenario, year)
				: 0.0;
		double debtDrag = company.debtSensitivity() * Math.min(m, 0.0);
		return m + company.exportRatio() * f + boomBonus + debtDrag;
	}

	private double averageMacroDrift(Scenario scenario, List<Company> companies, int year) {
		double sum = 0.0;
		for (Company company : companies) {
			sum += macroDrift(scenario, company, year);
		}
		return sum / companies.size();
	}

	/**
	 * target별로 영향받는 회사와 targetId (PRD "대상(시장, 업종 3개, 회사 9개)", "산업 상황:
	 * 같은 업종의 기업(모두)"): MARKET은 전체 회사, SECTOR는 뜨는 업종(BoomSector)이 같은 회사
	 * 전부(여러 개일 수 있음), COMPANY는 회사 1개만 영향을 받는다.
	 */
	private record NewsEffect(String targetId, Direction direction, List<Company> affected) {
	}

	/**
	 * 뉴스 3개(이슈 #99에서 2→3)를 뽑는다. {@code newsEffectFor}가 switch 식(expression)이라
	 * NewsTarget에 값이 추가되면 이 메서드가 컴파일되지 않는다 — switch 문(statement)과 달리
	 * 식은 전수 커버를 컴파일 타임에 강제한다.
	 */
	List<NewsEvent> drawNews(RandomGenerator rng, Scenario scenario, int year, Map<Company, double[]> shocks) {
		List<NewsEvent> yearNews = new ArrayList<>(NEWS_PER_YEAR);
		for (int i = 0; i < NEWS_PER_YEAR; i++) {
			NewsTarget target = NewsTarget.values()[rng.nextInt(NewsTarget.values().length)];
			int strength = 1 + rng.nextInt(3);

			NewsEffect effect = newsEffectFor(rng, target, scenario, year);
			double magnitude = drawNewsMagnitude(rng, strength);
			double signedMagnitude = (effect.direction() == Direction.UP ? 1 : -1) * magnitude;
			int startWeek = drawStartWeek(rng, SHOCK_DURATION_WEEKS);
			applyWeeklyShock(shocks, effect.affected(), signedMagnitude, absoluteWeek(year, startWeek),
					SHOCK_DURATION_WEEKS);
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
				List<Company> affected = companiesInBoomSector(boomSector);
				yield new NewsEffect(
						boomSector.name(),
						directionFor(rng, averageMacroDrift(scenario, affected, year)),
						affected);
			}
			case COMPANY -> {
				Company company = randomCompany(rng);
				yield new NewsEffect(
						company.code(),
						directionFor(rng, macroDrift(scenario, company, year)),
						List.of(company));
			}
		};
	}

	/**
	 * strength(1~3)는 NewsTemplate 매칭용으로만 쓰이고(S2 — 실제 충격 크기는 미래정보라
	 * NewsEvent에 저장하지 않음), 실제 가격에 반영되는 로그수익률 크기는 이 메서드가 strength별
	 * 확률표({@link #NEWS_MAGNITUDE_PROBABILITIES})에서 별도로 뽑는다 — 강도가 셀수록 큰
	 * 충격(0.40)이 나올 확률이 높아진다.
	 */
	double drawNewsMagnitude(RandomGenerator rng, int strength) {
		double[] probabilities = NEWS_MAGNITUDE_PROBABILITIES[strength - 1];
		double roll = rng.nextDouble();
		double cumulative = 0.0;
		for (int i = 0; i < probabilities.length; i++) {
			cumulative += probabilities[i];
			if (roll < cumulative) {
				return NEWS_MAGNITUDES[i];
			}
		}
		return NEWS_MAGNITUDES[NEWS_MAGNITUDES.length - 1]; // 부동소수 오차로 누적합이 1.0 미만일 때의 안전망
	}

	/** 사건의 반영 구간(durationWeeks)이 그 해(52주) 안에서 끝나도록, 지역 시작 주를 균등하게 뽑는다. */
	private int drawStartWeek(RandomGenerator rng, int durationWeeks) {
		return 1 + rng.nextInt(WEEKS_PER_YEAR - durationWeeks + 1);
	}

	private int absoluteWeek(int year, int localWeek) {
		return (year - 1) * WEEKS_PER_YEAR + localWeek;
	}

	private record RumorCandidate(int seat, Company company, Direction direction) {
	}

	/**
	 * 좌석마다 회사·방향을 먼저 다 뽑은 뒤("그 해 모든 좌석의 소문을 뽑은 다음에 처리"),
	 * 회사별로 모아서 처리한다. 같은 해 같은 회사에 UP·DOWN이 둘 다 있으면(충돌) 동전 던지기로
	 * 진짜 방향 하나를 정해 그 방향 전원 genuine=true·반대 전원 genuine=false로 만들고, 가격엔
	 * 그 방향으로 딱 1번만 반영한다(진 쪽의 반대 효과는 적용하지 않는다). 충돌이 없으면 각
	 * 후보가 독립적으로 적중·실패를 굴려 자기 효과를 내고, 같은 방향끼리 겹치면 그대로 쌓인다.
	 * 회사별 처리 순서는 {@link #COMPANIES} 선언 순서로 고정해 결정론을 유지한다(스펙이
	 * 순서까지 못박진 않았지만, RNG 소비 순서가 항상 같아야 "같은 seed → 같은 결과"가 성립함).
	 * 반환하는 리스트는 원래 좌석 인덱스 순서를 그대로 유지한다 — 6 시장 공개가 좌석 번호로
	 * 매칭하기 때문이다.
	 */
	List<RumorEvent> drawRumors(RandomGenerator rng, int seatCount, int year, Map<Company, double[]> shocks) {
		List<RumorCandidate> candidates = new ArrayList<>(Math.max(seatCount, 0));
		for (int seat = 0; seat < seatCount; seat++) {
			Company company = randomCompany(rng);
			Direction direction = rng.nextBoolean() ? Direction.UP : Direction.DOWN;
			candidates.add(new RumorCandidate(seat, company, direction));
		}

		Map<Company, List<RumorCandidate>> byCompany = new EnumMap<>(Company.class);
		for (RumorCandidate candidate : candidates) {
			byCompany.computeIfAbsent(candidate.company(), key -> new ArrayList<>()).add(candidate);
		}

		RumorEvent[] events = new RumorEvent[Math.max(seatCount, 0)];
		for (Company company : COMPANIES) {
			List<RumorCandidate> group = byCompany.get(company);
			if (group == null) {
				continue;
			}
			boolean hasUp = group.stream().anyMatch(candidate -> candidate.direction() == Direction.UP);
			boolean hasDown = group.stream().anyMatch(candidate -> candidate.direction() == Direction.DOWN);
			if (hasUp && hasDown) {
				resolveConflictingRumors(rng, company, group, year, shocks, events);
			} else {
				resolveAgreeingRumors(rng, company, group, year, shocks, events);
			}
		}
		return Arrays.asList(events);
	}

	/** 같은 해 같은 회사에 방향이 엇갈린 소문이 동시에 있을 때: 동전 던지기로 진짜 방향 하나만 정해 1번만 반영한다. */
	private void resolveConflictingRumors(RandomGenerator rng, Company company, List<RumorCandidate> group,
			int year, Map<Company, double[]> shocks, RumorEvent[] events) {
		Direction winner = rng.nextBoolean() ? Direction.UP : Direction.DOWN;
		for (RumorCandidate candidate : group) {
			boolean genuine = candidate.direction() == winner;
			events[candidate.seat()] = new RumorEvent(company.code(), candidate.direction(), genuine);
		}
		int startWeek = drawStartWeek(rng, SHOCK_DURATION_WEEKS);
		double signedMagnitude = (winner == Direction.UP ? 1 : -1) * RUMOR_HIT_LOG_RETURN;
		applyWeeklyShock(shocks, List.of(company), signedMagnitude, absoluteWeek(year, startWeek),
				SHOCK_DURATION_WEEKS);
	}

	/** 충돌이 없는 회사(한 방향만 있거나, 같은 방향이 여러 개): 후보마다 독립적으로 적중·실패를 굴려 스택한다. */
	private void resolveAgreeingRumors(RandomGenerator rng, Company company, List<RumorCandidate> group,
			int year, Map<Company, double[]> shocks, RumorEvent[] events) {
		for (RumorCandidate candidate : group) {
			boolean genuine = rng.nextDouble() < RUMOR_HIT_PROBABILITY;
			events[candidate.seat()] = new RumorEvent(company.code(), candidate.direction(), genuine);
			int startWeek = drawStartWeek(rng, SHOCK_DURATION_WEEKS);
			int sign = candidate.direction() == Direction.UP ? 1 : -1;
			double signedMagnitude = sign * (genuine ? RUMOR_HIT_LOG_RETURN : RUMOR_MISS_LOG_RETURN);
			applyWeeklyShock(shocks, List.of(company), signedMagnitude, absoluteWeek(year, startWeek),
					SHOCK_DURATION_WEEKS);
		}
	}

	/**
	 * drift의 절댓값이 {@link #DRIFT_ZERO_EPSILON}보다 작으면(정확히 0인 경우 포함) 방향을 정할
	 * 근거가 없어 동전 던지기로 정한다. 예: 위기 NORMAL+회복 SLOW+5년차는 거시 경로가 정확히
	 * 균형점을 지나 marketGrowth가 0이 된다. 그 외엔 부호 그대로 UP/DOWN. 뉴스 방향은 언제나
	 * 그 해 실제 거시 흐름과 정확히 일치해야 한다(PRD F6-2) — SECTOR·COMPANY도 이슈 #81부터는
	 * {@link #macroDrift} 부호를 그대로 쓰므로, 뜨는 업종과 일치하는 회사·업종이라도 그 해가
	 * 전반적으로 나쁘면 DOWN이 나올 수 있다(전에는 "뜨는 업종과 일치하면 항상 UP"이라 뉴스만
	 * 보고 뜨는 업종을 추론할 수 있었는데, 이걸 막은 것). 패키지 전용 — 테스트에서 drift==0일
	 * 때와 그 근처일 때 동전 던지기가 유지되는지 직접 확인한다.
	 */
	Direction directionFor(RandomGenerator rng, double drift) {
		double normalized = Math.abs(drift) < DRIFT_ZERO_EPSILON ? 0.0 : drift;
		if (normalized == 0.0) {
			return rng.nextBoolean() ? Direction.UP : Direction.DOWN;
		}
		return normalized > 0 ? Direction.UP : Direction.DOWN;
	}

	/**
	 * 뉴스·소문·돌발 급등/급락 충격을 "그 해 누적치"가 아니라 실제 영향이 미치는 주차 구간에
	 * 직접 쪼개 더한다 — durationWeeks로 나눈 몫을 absoluteStartWeek부터 그만큼의 연속된 주에
	 * 균등하게 반영한다(PRD "주가 식"의 e_{c,w}). 뉴스 1개가 여러 회사에 영향을 주면(affected가
	 * 여러 개), 그 회사들 전부가 같은 시작 주·같은 크기를 받는다. 패키지 전용 — 테스트에서 구간
	 * 안/밖 주차에 미치는 영향을 직접 확인한다.
	 */
	void applyWeeklyShock(Map<Company, double[]> weeklyShocks, List<Company> affected,
			double signedMagnitude, int absoluteStartWeek, int durationWeeks) {
		double perWeek = signedMagnitude / durationWeeks;
		for (Company company : affected) {
			double[] arr = weeklyShocks.get(company);
			for (int week = absoluteStartWeek; week < absoluteStartWeek + durationWeeks; week++) {
				arr[week - 1] += perWeek;
			}
		}
	}

	private Company randomCompany(RandomGenerator rng) {
		return COMPANIES[rng.nextInt(COMPANIES.length)];
	}

	/** 회사 1곳의 매 판 변동성 1개를 뽑는다(이슈 #99, VOLATILITY_MIN~MAX 범위). 패키지 전용 —
	 * 테스트에서 범위·독립성을 직접 확인한다. */
	double drawVolatility(RandomGenerator rng) {
		return VOLATILITY_MIN + rng.nextDouble() * VOLATILITY_RANGE;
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

	/** volatility(연 단위)를 주 단위 표준편차로 환산한다. 이슈 #99부터 회사 enum 고정값이 아니라
	 * 매 판 랜덤으로 뽑힌 값을 받는다({@link #generateOnce} 참고). 패키지 전용 — 테스트에서 이
	 * 환산 자체를 직접 확인한다. */
	double weeklyVolatility(double volatility) {
		return volatility * WEEKLY_VOLATILITY_SCALE;
	}

	/**
	 * 부도 기준선. 최소 1원을 보장한다 — 기준가가 아주 낮으면(현재 회사들엔 없지만 placeholder라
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
	 * 회사 1곳의 돌발 급등 또는 급락 일정(이슈 #81/#99). portion은 그 주에 더할 충격분(있으면,
	 * 급등이면 양수·급락이면 음수), bubblePortion은 그중 "거품"인 충격분만(거품이 아니면 0) —
	 * 둘 다 길이 520. {@link #generateCandles}가 급등·급락 두 스케줄의 값을 더해 매주 portion은
	 * 그대로 더하고, bubblePortion만 gap 감쇠 계산에 쓴다 — 둘 다 선형이라 하나의 gap으로
	 * 합산해도 각자 따로 계산한 것과 수학적으로 동일하다.
	 */
	record EventSchedule(double[] portion, double[] bubblePortion) {
	}

	/**
	 * 돌발 급등(이슈 #81, 이슈 #99에서 확률·크기·기간 재조정). 회사마다 해마다 일정 확률로
	 * 터지고(뜨는 업종이면 더 자주), 터지면 큰 폭의 상승(+50%~+150%)을 4~8주(매 발동마다 랜덤)에
	 * 걸쳐 나눠 반영한다. 거품일 확률도 뜨는 업종이면 더 낮다(뜨는 업종의 급등은 실체가 있어 안
	 * 꺼질 가능성이 높다는 의도) — 거품이면 {@link #generateCandles}의 gap 감쇠로 시간이 지나며
	 * 서서히 되돌아가고, 아니면 영구히 남는다. 가격 반영까지만 하고 SUDDEN_EVENT 전송이나 뉴스
	 * 힌트(F6-7, 모듈 6)는 이 메서드의 책임이 아니다(아직 없음). 패키지 전용 — 테스트에서
	 * 발동확률·크기·기간·거품확률 분포를 직접 확인한다.
	 */
	EventSchedule drawSurges(RandomGenerator rng, Scenario scenario, Company company) {
		boolean boomCompany = company.boomSector() == scenario.boomSector();
		double activationProbability = boomCompany ? SURGE_PROBABILITY_BOOM : SURGE_PROBABILITY_NORMAL;
		double bubbleProbability = boomCompany ? SURGE_BUBBLE_PROBABILITY_BOOM : SURGE_BUBBLE_PROBABILITY_NORMAL;
		return drawSpikes(rng, activationProbability, SURGE_MIN_LOG_RETURN, SURGE_LOG_RETURN_RANGE,
				bubbleProbability);
	}

	/**
	 * 돌발 급락(신규, 이슈 #99). {@link #drawSurges}와 완전히 같은 메커니즘이고 부호·확률만
	 * 반대다 — 발동확률은 호황 기업이 더 낮고(1%, 급등은 더 높았던 8%) 일반 기업이 더 높다(4%),
	 * 크기는 -25%~-55%, 거품확률은 급등과 같은 값을 그대로 재사용한다. 돌발 급락은 상승이
	 * 없다(급락만). 패키지 전용 — 테스트에서 발동확률·크기·기간·거품확률 분포를 직접 확인한다.
	 */
	EventSchedule drawCrashes(RandomGenerator rng, Scenario scenario, Company company) {
		boolean boomCompany = company.boomSector() == scenario.boomSector();
		double activationProbability = boomCompany ? CRASH_PROBABILITY_BOOM : CRASH_PROBABILITY_NORMAL;
		double bubbleProbability = boomCompany ? SURGE_BUBBLE_PROBABILITY_BOOM : SURGE_BUBBLE_PROBABILITY_NORMAL;
		return drawSpikes(rng, activationProbability, CRASH_LOWER_LOG_RETURN, CRASH_LOG_RETURN_RANGE,
				bubbleProbability);
	}

	/** {@link #drawSurges}/{@link #drawCrashes}가 공유하는 뼈대 — 부호는 magnitudeBase/magnitudeRange에 이미 반영돼 있다. */
	private EventSchedule drawSpikes(RandomGenerator rng, double activationProbability, double magnitudeBase,
			double magnitudeRange, double bubbleProbability) {
		double[] portion = new double[TOTAL_WEEKS];
		double[] bubblePortion = new double[TOTAL_WEEKS];

		for (int year = 1; year <= YEARS; year++) {
			if (rng.nextDouble() >= activationProbability) {
				continue;
			}
			double magnitude = magnitudeBase + rng.nextDouble() * magnitudeRange;
			int duration = SPIKE_DURATION_MIN_WEEKS
					+ rng.nextInt(SPIKE_DURATION_MAX_WEEKS - SPIKE_DURATION_MIN_WEEKS + 1);
			int startWeek = drawStartWeek(rng, duration);
			boolean bubble = rng.nextDouble() < bubbleProbability;
			int absoluteStart = absoluteWeek(year, startWeek);
			double perWeek = magnitude / duration;
			for (int week = absoluteStart; week < absoluteStart + duration; week++) {
				portion[week - 1] += perWeek;
				if (bubble) {
					bubblePortion[week - 1] += perWeek;
				}
			}
		}
		return new EventSchedule(portion, bubblePortion);
	}

	/**
	 * 변동폭 캡(S10)을 먼저 적용해 그 주의 "정상" 종가를 구하고, 그 값이 부도 기준선({@link
	 * #defaultFloor}, 항상 1원 이상) 이하일 때만 부도로 덮어쓴다 — 변동폭 캡과 부도 예외가
	 * 섞이지 않는다. 기준선이 항상 1원 이상이므로, 종가가 정확히 0이 되는 경우는 항상 이
	 * 부도 분기를 거친다 (반올림만으로 우연히 0이 되는 경우는 없다).
	 * 부도 이후에도 매주 {@code rng.nextGaussian()}은 계속 뽑고 버린다 — 회사마다 순서대로
	 * 같은 RNG를 공유하므로, 부도 시점에 따라 뽑는 횟수가 달라지면 다음 회사의 스트림 위치가
	 * 밀려 "A가 언제 부도났는지가 B의 결과에 영향을 주는" 우연한 결합이 생기기 때문이다.
	 * 돌발 급등·급락의 gap은 defaulted가 아닐 때만 갱신된다 — 부도 후엔 가격이 영원히 0이라
	 * 갱신이 멈춰도 아무 영향이 없다. 패키지 전용 — 테스트에서 뉴스·소문·돌발 급등/급락 충격이
	 * 정확한 반영 구간에서만 적용되는지, 거품이 gap 감쇠로 서서히 되돌아가는지 직접 확인한다.
	 */
	CandleResult generateCandles(RandomGenerator rng, Scenario scenario, Company company, double[] shocks,
			EventSchedule surge, EventSchedule crash, double volatility) {
		List<Candle> weeks = new ArrayList<>(TOTAL_WEEKS);
		long price = company.basePrice();
		long floor = defaultFloor(company.basePrice());
		boolean defaulted = false;
		Integer defaultWeek = null;
		double gap = 0.0;

		for (int week = 1; week <= TOTAL_WEEKS; week++) {
			double epsilon = rng.nextGaussian();
			long open = price;
			long close;

			if (defaulted) {
				close = 0L;
			} else {
				int year = ((week - 1) / WEEKS_PER_YEAR) + 1;
				double e = shocks[week - 1];
				double spikeThisWeek = surge.portion()[week - 1] + crash.portion()[week - 1];
				double bubbleThisWeek = surge.bubblePortion()[week - 1] + crash.bubblePortion()[week - 1];

				double r = macroDrift(scenario, company, year) / WEEKS_PER_YEAR
						+ e
						+ (spikeThisWeek - gap * SPIKE_DECAY_RATE)
						+ weeklyVolatility(volatility) * epsilon;
				gap = gap * (1 - SPIKE_DECAY_RATE) + bubbleThisWeek;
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
