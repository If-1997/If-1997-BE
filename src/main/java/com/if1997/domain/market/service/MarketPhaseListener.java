package com.if1997.domain.market.service;

import static com.if1997.global.notification.RoomNotifications.notifyRoom;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ThreadLocalRandom;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;

import io.micrometer.core.instrument.MeterRegistry;

import com.if1997.contract.engine.ScenarioProvider;
import com.if1997.contract.event.RoomBroadcaster;
import com.if1997.contract.game.GameScriptGenerator;
import com.if1997.contract.game.PhaseListener;
import com.if1997.contract.game.PhaseListenerOrder;
import com.if1997.contract.game.SnapshotPart;
import com.if1997.contract.market.MarketContent;
import com.if1997.contract.market.MarketView;
import com.if1997.contract.model.Candle;
import com.if1997.contract.model.Direction;
import com.if1997.contract.model.GameRules;
import com.if1997.contract.model.GameScript;
import com.if1997.contract.model.NewsEvent;
import com.if1997.contract.model.NewsTarget;
import com.if1997.contract.model.Phase;
import com.if1997.contract.model.Reveal;
import com.if1997.contract.model.RevealedRumor;
import com.if1997.contract.model.RumorEvent;
import com.if1997.contract.model.Seat;
import com.if1997.contract.room.RoomContext;
import com.if1997.domain.market.dto.event.CandlePayload;
import com.if1997.domain.market.dto.event.CandlePayload.CandleDto;
import com.if1997.domain.market.dto.event.CompanyDefaultedPayload;
import com.if1997.domain.market.dto.event.NewsPublishedPayload;
import com.if1997.domain.market.dto.event.NewsPublishedPayload.NewsItem;
import com.if1997.domain.market.dto.event.RumorReceivedPayload;
import com.if1997.domain.market.dto.response.MarketSnapshot;

/**
 * 시장 공개 (모듈 6, F6-2~F6-6). 게임 루프(4)가 방 락 안에서 PhaseListener로 부른다.
 *
 * <p>onGameStart에서 이 판의 seed를 하나 뽑는다 — 이게 유일한 난수 지점이고, 이후 모든 값은 이
 * seed에서 결정론적으로 파생된 GameScript를 그대로 읽기만 한다 (AGENTS.md 절대 규칙 5). NEWS
 * 단계마다 뉴스 2개와 자리별 소문 1개를 배포하고(F6-2, F6-3), 지켜보기 틱마다 주봉을 하나씩
 * 공개하고(F6-4) 그 틱에 회사가 막 부도났으면 COMPANY_DEFAULTED도 같이 보낸다(F6-5, 지연 없이
 * 즉시). 공개된 주차는 {@link MarketState}에 기록해 MarketView로 조회할 때 아직 안 지난 주차가
 * 새어나가지 않게 막는다 (S2, S3).
 *
 * <p>뉴스·소문 문구는 7(콘텐츠 데이터) {@link MarketContent}에서 고르는데, 조합마다 후보가 여럿이라
 * 고르는 기준이 필요하다 — 이미 결정론적인 값들(턴·회사 코드·방향 등)만으로 해시 인덱스를 뽑아서,
 * 같은 GameScript면 항상 같은 문구가 나오게 한다(새 난수 소스를 추가하지 않는다).
 *
 * <p>{@link #reveal}은 원래 F6-6(결과 공개) 몫인데, 9(RankingService.onGameEnd)가 게임이 끝나자마자
 * 바로 호출해 이미 실제로 쓰이고 있어 #35에서 동작하는 구현을 먼저 넣었다 — 그렇지 않으면
 * MarketView 빈이 없어 기동 자체가 실패한다. 게임 진행 중 호출을 막는
 * 안전장치(S2 방어 코드, G3)는 {@link MarketState#isEnded}로 여기서 완성한다 — {@link #onGameEnd}가
 * 불리기 전까지는 reveal()이 예외를 던진다. 이 가드는 "내 onGameEnd가 RankingService.onGameEnd보다
 * 먼저 불린다"는 순서에 기댄다 — {@link PhaseListenerOrder}의 MARKET&lt;RANKING 상수 값이 그 순서를
 * 고정하고 있으니, 나중에 그 상수를 바꿀 때는 이 의존성을 꼭 염두에 둬야 한다(리뷰에서 지적됨).
 *
 * <p>{@link #onGameEnd}에서 {@link MarketState}를 정상 종료(aborted=false)면 지우지 않는다 —
 * reveal()은 실제로는 딱 한 번, RankingService.onGameEnd가 끝날 때만 불리고(결과는 그 뒤
 * GameResultStore에 캐시돼 /result는 reveal()을 다시 안 부른다) 그 호출 순서(6→8→9→10a)가 이
 * 클래스의 onGameEnd "뒤"에 온다 — 같은 종료 처리 묶음 안에서 나보다 늦게 불리는 리스너가 아직 쓸
 * 데이터를, 내 onGameEnd에서 먼저 지워버릴 수는 없다는 뜻이다. 모든 리스너가 끝난 뒤에 정리할
 * 훅이 PhaseListener엔 없어서, 제일 마지막에 불리는 10a가 다 읽은 뒤 {@link #release}로 대신 정리한다
 * ({@link com.if1997.contract.market.MarketView#release} 참고, 리뷰에서 지적되기 전까진 아무도 안 지워
 * 서버가 떠 있는 동안 계속 쌓였다). 중단(aborted=true)은 다르다 — RankingService가 그 경우
 * reveal()을 아예 안 부르므로, 늦게 불리는 리스너가 쓸 데이터가 없어 바로 지워도 안전하다(리뷰에서
 * 제안받음) — {@link #onGameEnd} 구현 참고.
 */
@Service
@Order(PhaseListenerOrder.MARKET)
public class MarketPhaseListener implements PhaseListener, MarketView, SnapshotPart {

	private static final Logger log = LoggerFactory.getLogger(MarketPhaseListener.class);

	static final String SNAPSHOT_KEY = "market";

	private final GameScriptGenerator gameScriptGenerator;
	private final MarketContent contentService;
	private final RoomBroadcaster roomBroadcaster;
	private final ConcurrentMap<String, MarketState> statesByRoomId = new ConcurrentHashMap<>();
	/** 부도난 회사의 뉴스를 시장 전체로 바꿀 때 그 해 실제 거시 성장률을 다시 구하는 데만 쓴다 (asMarketNews 참고). */
	private final ScenarioProvider scenarioConfig;
	private final MeterRegistry registry;

	public MarketPhaseListener(
			GameScriptGenerator gameScriptGenerator, MarketContent contentService, RoomBroadcaster roomBroadcaster,
			ScenarioProvider scenarioConfig, MeterRegistry registry) {
		this.scenarioConfig = scenarioConfig;
		this.gameScriptGenerator = gameScriptGenerator;
		this.contentService = contentService;
		this.roomBroadcaster = roomBroadcaster;
		this.registry = registry;
		// 0으로 미리 등록해 둔다 — 안 그러면 첫 발생이 Prometheus increase()에 안 잡힌다(AI 리뷰 지적).
		// onPlaybackTick은 상태가 없으면 IllegalStateException을 던져 GameLoopService의 재시도 카운터로
		// 흘러가므로(중복 집계 방지), 여기서는 phaseStart·gameEnd만 등록한다.
		registry.counter("game.request.orphaned", "listener", "MarketPhaseListener", "event", "phaseStart");
		registry.counter("game.request.orphaned", "listener", "MarketPhaseListener", "event", "gameEnd");
		registry.counter("notification.send.failed", "source", "market_seat");
		registry.counter("notification.send.failed", "source", "room_notification");
	}

	/** 게임이 이미 끝났거나 시작 전인데 요청이 온 경우를 listener·event 태그로 모은다(F15-2, 이슈 #106). */
	private void orphanedRequest(String event) {
		registry.counter("game.request.orphaned", "listener", "MarketPhaseListener", "event", event).increment();
	}

	@Override
	public void onGameStart(RoomContext room, String gameId) {
		List<Seat> seats = room.seats();
		long seed = ThreadLocalRandom.current().nextLong();
		GameScript script = gameScriptGenerator.generate(seed, seats.size());
		List<Integer> seatNumbers = seats.stream().map(Seat::seat).toList();
		statesByRoomId.put(room.roomId(), new MarketState(seed, script, seatNumbers));
	}

	@Override
	public void onGameStartFailed(RoomContext room) {
		statesByRoomId.remove(room.roomId());
	}

	@Override
	public void onPhaseStart(RoomContext room, int turn, Phase phase) {
		MarketState state = statesByRoomId.get(room.roomId());
		if (state == null) {
			orphanedRequest("phaseStart");
			log.warn("시작하지 않은 게임의 단계 전환: roomId={}, turn={}, phase={}", room.roomId(), turn, phase);
			return;
		}
		state.enterPhase(turn, phase);
		if (phase != Phase.NEWS) {
			return;
		}
		publishNews(room.roomId(), state, turn);
		publishRumors(room, state, turn);
	}

	@Override
	public void onPlaybackTick(RoomContext room, int turn, int week) {
		MarketState state = statesByRoomId.get(room.roomId());
		if (state == null) {
			throw new IllegalStateException("주봉을 공개할 시장 상태가 없습니다.");
		}
		if (state.isRevealed(turn, week)) {
			return;
		}
		// 상태를 먼저 갱신하고 나서 알린다 — 반대 순서면, 알림을 받은 클라이언트(혹은 다른 스레드의
		// REST 요청)가 그 즉시 조회했을 때 아직 revealedGlobalWeek가 안 올라가 있어 "공개 안 됨"으로
		// 잘못 걸릴 수 있다(리뷰에서 지적됨).
		var candle = candlePayload(state.script(), turn, week);
		state.markRevealed(turn, week);
		notifyRoom(roomBroadcaster, room.roomId(), MarketEvents.CANDLE, candle, registry);
		notifyJustDefaulted(room.roomId(), state.script(), turn, week);
	}

	@Override
	public void onGameEnd(RoomContext room, boolean aborted) {
		MarketState state = statesByRoomId.get(room.roomId());
		if (state == null) {
			orphanedRequest("gameEnd");
			log.warn("시작하지 않은 게임의 종료 요청: roomId={}, aborted={}", room.roomId(), aborted);
			return;
		}
		// aborted여도 세운다 — "게임이 어떻게 끝났든 끝난 뒤"라는 사실은 같고(G3/S2는 진행 "중"
		// 노출만 막는다), 지금 유일한 실제 호출자(9번 RankingService)는 aborted면 reveal()을
		// 아예 안 부르니 실질적으로는 영향이 없다.
		state.markEnded();
		if (aborted) {
			// 중단된 판은 9번(RankingService)이 reveal()을 절대 안 부르므로(결과를 안 남김),
			// 이 방의 MarketState를 더 들고 있을 이유가 없다 — 바로 정리한다(리뷰에서 제안받음).
			// 정상 종료(aborted=false)는 여전히 안 지운다 — reveal()이 RankingService.onGameEnd
			// (나보다 늦게 불림, 클래스 Javadoc 참고)에서 바로 이어서 쓰기 때문이다. 그 사이 같은
			// 방에서 새 게임이 시작됐으면(state가 바뀌었으면) 지우지 않는다.
			statesByRoomId.remove(room.roomId(), state);
		}
	}

	// ===== SnapshotPart (12 새로고침 복구가 읽는다) =====

	@Override
	public String key() {
		return SNAPSHOT_KEY;
	}

	@Override
	public Object snapshotFor(String roomId, int seat) {
		MarketState state = statesByRoomId.get(roomId);
		if (state == null) {
			return null;
		}
		return new MarketSnapshot(
				state.currentTurn(), state.currentPhase(),
				revealedCandlesOf(state), pastNewsOf(state), myRumorsOf(state, seat), defaultedCompaniesOf(state));
	}

	private List<CandlePayload> revealedCandlesOf(MarketState state) {
		int revealed = state.revealedGlobalWeek();
		List<CandlePayload> candles = new ArrayList<>(revealed);
		for (int globalWeek = 1; globalWeek <= revealed; globalWeek++) {
			int turn = ((globalWeek - 1) / GameRules.WEEKS_PER_TURN) + 1;
			int week = ((globalWeek - 1) % GameRules.WEEKS_PER_TURN) + 1;
			candles.add(candlePayload(state.script(), turn, week));
		}
		return candles;
	}

	/** publishNews와 같은 newsItemsOf를 그대로 써서 1~currentTurn의 뉴스를 다시 구성한다 —
	 * 실제 전송이 섞인 publishNews 자체는 건드리지 않는다. */
	private List<NewsPublishedPayload> pastNewsOf(MarketState state) {
		List<NewsPublishedPayload> history = new ArrayList<>(state.currentTurn());
		for (int turn = 1; turn <= state.currentTurn(); turn++) {
			Map<String, Long> startPrices = turnStartPrices(state, turn);
			List<NewsItem> items = newsItemsOf(state, turn);
			history.add(new NewsPublishedPayload(turn, items, startPrices));
		}
		return history;
	}

	/** seatNumbers.indexOf로 "실제 좌석 → 리스트 인덱스"를 바꾼 뒤 그 자리 몫만 다시 구성한다. */
	private List<RumorReceivedPayload> myRumorsOf(MarketState state, int seat) {
		List<Integer> seatNumbers = state.seatNumbers();
		int index = seatNumbers.indexOf(seat);
		if (index < 0) {
			return List.of();
		}
		GameScript script = state.script();
		List<RumorReceivedPayload> mine = new ArrayList<>();
		for (int turn = 1; turn <= state.currentTurn(); turn++) {
			List<RumorEvent> rumors = script.rumors().get(turn);
			if (index >= rumors.size()) {
				continue;
			}
			RumorEvent rumor = rumors.get(index);
			String companyCode = effectiveRumorCompany(script, turn, index, rumor.companyCode());
			List<MarketContent.Rumor> templates = contentService.findRumorTemplates(companyCode, rumor.direction());
			MarketContent.Rumor template = pick(templates, turn, index, companyCode, rumor.direction().name());
			mine.add(new RumorReceivedPayload(turn, template.text()));
		}
		return mine;
	}

	/** defaultWeek가 있어도 아직 공개된 주차를 지나지 않았으면 숨긴다 (S2). */
	private Set<String> defaultedCompaniesOf(MarketState state) {
		Set<String> defaulted = new HashSet<>();
		for (Map.Entry<String, Integer> entry : state.script().defaults().entrySet()) {
			if (entry.getValue() <= state.revealedGlobalWeek()) {
				defaulted.add(entry.getKey());
			}
		}
		return defaulted;
	}

	/** F6-5: 부도가 공개되는 바로 그 틱에 알린다 — 검증 규칙상 한 판에 부도는 최대 1개지만, 방어적으로 전부 확인한다. */
	private void notifyJustDefaulted(String roomId, GameScript script, int turn, int week) {
		int globalWeek = (turn - 1) * GameRules.WEEKS_PER_TURN + week;
		for (Map.Entry<String, Integer> entry : script.defaults().entrySet()) {
			if (entry.getValue() == globalWeek) {
				notifyRoom(roomBroadcaster, roomId, MarketEvents.COMPANY_DEFAULTED,
						new CompanyDefaultedPayload(entry.getKey(), turn, week), registry);
			}
		}
	}

	/**
	 * 같은 턴의 뉴스 2개가 대상·방향·세기까지 똑같이 뽑히면(엔진 기준 턴당 약 1/18) pick() 키가
	 * 같아져 같은 문구가 두 번 나갈 수 있었다(리뷰에서 지적됨) — 이미 고른 문구 id는 그 턴 안에서
	 * 제외하고 고른다. MarketContent가 조합마다 문구를 최소 3개 보장하므로(뉴스는 한 턴에 2개뿐),
	 * 하나를 제외해도 항상 고를 후보가 남는다.
	 */
	private void publishNews(String roomId, MarketState state, int turn) {
		Map<String, Long> startPrices = turnStartPrices(state, turn); // 미공개 주차 가드 포함 — tradePrice와 같은 값
		List<NewsItem> items = newsItemsOf(state, turn);
		notifyRoom(roomBroadcaster, roomId, MarketEvents.NEWS_PUBLISHED,
				new NewsPublishedPayload(turn, items, startPrices), registry);
	}

	/**
	 * 그 턴의 뉴스 항목(대상·방향·세기 선택 + 이미 부도난 회사 치환 + 문구 고르기)을 만든다.
	 * publishNews(실제 방송)와 pastNewsOf(스냅샷 재구성)가 이 메서드 하나를 같이 써서, 나중에 선택
	 * 규칙이 바뀌어도(예: #60처럼 치환 규칙 추가) 두 경로가 따로 고쳐지다 어긋나는 일이 없다
	 * (리뷰에서 지적됨 — 전에는 반복문 전체가 두 곳에 복붙돼 있었다).
	 */
	private List<NewsItem> newsItemsOf(MarketState state, int turn) {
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

	/**
	 * 이미 부도난 회사를 가리키는 뉴스는 이상하다("OOO 수출 호조"인데 OOO는 이미 상장폐지) — 로컬
	 * 시뮬레이션으로 직접 플레이해보다가 발견함(이슈 #60). 그렇다고 그냥 빼면 F6-2("뉴스 2개가
	 * 모두에게 감")가 깨지므로, 같은 방향·세기의 시장 전체 뉴스로 바꿔서 보여준다. 엔진이 만든
	 * {@link GameScript}의 NewsEvent·가격 충격은 그대로 두고(새 seed로 재생성하지 않음, S4 보존),
	 * 방송용 표시만 바꾼다. SECTOR 뉴스는 특정 회사 이름을 콕 집지 않으니 그대로 둔다. 패키지 전용 —
	 * 테스트에서 이 판정 자체를 직접 확인한다.
	 */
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
	 * {@link ScenarioProvider}로 그 해 거시 성장률을 다시 구해 방향을 새로 정한다 — {@link
	 * StockPriceEngine#directionFor}와 같은 부호 규칙이지만, 0 판정은 엄밀한 {@code ==0.0}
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

	/** 좌석 번호는 onGameStart 때 찍어 둔 스냅샷(state.seatNumbers())을 쓴다 — reveal()과 같은 소스로 통일해서
	 * "소문이 실제로 간 자리"와 "결과 공개 때 보여주는 자리"가 항상 같은 기준으로 매겨지게 한다. */
	private void publishRumors(RoomContext room, MarketState state, int turn) {
		List<RumorEvent> rumors = state.script().rumors().get(turn);
		List<Integer> seatNumbers = state.seatNumbers();
		int count = Math.min(rumors.size(), seatNumbers.size());
		for (int i = 0; i < count; i++) {
			RumorEvent rumor = rumors.get(i);
			String companyCode = effectiveRumorCompany(state.script(), turn, i, rumor.companyCode());
			List<MarketContent.Rumor> templates = contentService.findRumorTemplates(companyCode, rumor.direction());
			MarketContent.Rumor template = pick(templates, turn, i, companyCode, rumor.direction().name());
			notifySeat(room.roomId(), seatNumbers.get(i), MarketEvents.RUMOR_RECEIVED,
					new RumorReceivedPayload(turn, template.text()));
		}
	}

	/**
	 * 소문은 뉴스와 달리 "시장 전체" 같은 대안이 없다 — 회사 1개를 콕 집는 게 소문의 본질이다. 이미
	 * 부도난 회사를 가리키면(뉴스와 같은 이유, 이슈 #60) 다른 회사로 바꿔서 보여준다. pick()과 같은
	 * 결정론적 해시로 골라서 같은 GameScript·같은 턴·같은 자리면 항상 같은 회사로 바뀐다 — {@link
	 * #reveal}도 정확히 같은 메서드를 써서, 생방송 때 본 회사와 결과 공개 때 보는 회사가 어긋나지
	 * 않는다. 검증 규칙상 한 판에 부도는 최대 1개라, "원래 회사를 뺀 나머지"는 항상 전부 살아있는
	 * 회사다. 패키지 전용 — 테스트에서 이 대체 자체를 직접 확인한다.
	 */
	String effectiveRumorCompany(GameScript script, int turn, int seat, String originalCompanyCode) {
		Integer defaultWeek = script.defaults().get(originalCompanyCode);
		if (defaultWeek == null || (turn - 1) * GameRules.WEEKS_PER_TURN < defaultWeek) {
			return originalCompanyCode;
		}
		List<String> candidates = script.candles().keySet().stream()
				.filter(code -> !code.equals(originalCompanyCode))
				.sorted()
				.toList();
		return pick(candidates, turn, seat, originalCompanyCode, "rumor-substitute");
	}

	/**
	 * 그 턴 1주차 시가 = n-1턴 마지막 종가 (1턴이면 basePrice) — {@link #tradePrice}와 같은 값이다.
	 * tradePrice/revealedClose/isDefaulted와 똑같이 미공개 주차 가드를 거친다 — 가드 없이 방 전체에
	 * 뿌리는 경로였다면, 이전 턴이 다 안 지난 채로 NEWS가 잘못 불려도 조용히 미래 정보가 샐 수
	 * 있었다(리뷰에서 지적됨).
	 */
	private Map<String, Long> turnStartPrices(MarketState state, int turn) {
		requireRevealed(state, turn - 1, GameRules.WEEKS_PER_TURN);
		Map<String, Long> prices = new LinkedHashMap<>();
		int listIndex = (turn - 1) * GameRules.WEEKS_PER_TURN;
		for (Map.Entry<String, List<Candle>> entry : state.script().candles().entrySet()) {
			prices.put(entry.getKey(), entry.getValue().get(listIndex).open());
		}
		return prices;
	}

	private CandlePayload candlePayload(GameScript script, int turn, int week) {
		int listIndex = (turn - 1) * GameRules.WEEKS_PER_TURN + (week - 1);
		Map<String, CandleDto> companies = new LinkedHashMap<>();
		for (Map.Entry<String, List<Candle>> entry : script.candles().entrySet()) {
			Candle candle = entry.getValue().get(listIndex);
			companies.put(entry.getKey(), new CandleDto(candle.open(), candle.high(), candle.low(), candle.close()));
		}
		return new CandlePayload(turn, week, companies);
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

	// ----- MarketView -----

	@Override
	public long tradePrice(String roomId, String companyCode, int turn) {
		MarketState state = requireState(roomId);
		// 턴 n의 매매 가격(=n-1턴 마지막 종가)은 n-1턴이 다 지나야 아는 값이다. turn을 미리(아직
		// 지켜보기가 안 끝난 턴으로) 넘기면 아직 공개 안 된 주차가 새어나갈 수 있어 revealedClose와
		// 똑같이 막는다(리뷰에서 지적됨). turn=1이면 n-1=0턴 52주 공개 여부를 묻는 셈인데,
		// revealedGlobalWeek가 항상 0에서 시작해 이 경우는 항상 통과한다(게임 시작 가격은 항상 앎).
		requireRevealed(state, turn - 1, GameRules.WEEKS_PER_TURN);
		int listIndex = (turn - 1) * GameRules.WEEKS_PER_TURN;
		return state.script().candles().get(companyCode).get(listIndex).open();
	}

	@Override
	public long revealedClose(String roomId, String companyCode, int turn, int week) {
		MarketState state = requireState(roomId);
		requireRevealed(state, turn, week);
		int listIndex = (turn - 1) * GameRules.WEEKS_PER_TURN + (week - 1);
		return state.script().candles().get(companyCode).get(listIndex).close();
	}

	@Override
	public boolean isDefaulted(String roomId, String companyCode, int turn, int week) {
		MarketState state = requireState(roomId);
		requireRevealed(state, turn, week);
		Integer defaultWeek = state.script().defaults().get(companyCode);
		int globalWeek = (turn - 1) * GameRules.WEEKS_PER_TURN + week;
		return defaultWeek != null && globalWeek >= defaultWeek;
	}

	@Override
	public Reveal reveal(String roomId) {
		MarketState state = requireEndedState(roomId, "reveal");
		GameScript script = state.script();
		List<Integer> seatNumbers = state.seatNumbers();
		List<RevealedRumor> revealed = new ArrayList<>();
		for (Map.Entry<Integer, List<RumorEvent>> entry : script.rumors().entrySet()) {
			int turn = entry.getKey();
			List<RumorEvent> rumors = entry.getValue();
			int count = Math.min(rumors.size(), seatNumbers.size());
			for (int i = 0; i < count; i++) {
				RumorEvent rumor = rumors.get(i);
				// 생방송(publishRumors) 때 본 회사와 어긋나지 않게 같은 대체 규칙을 그대로 쓴다.
				String companyCode = effectiveRumorCompany(script, turn, i, rumor.companyCode());
				boolean substituted = !companyCode.equals(rumor.companyCode());
				// genuine은 원래(죽은) 회사의 그 해 가격 충격을 근거로 정해진 값이라, 화면에 보여주는
				// 회사가 바뀌면 그 값이 그 회사와 무관해진다(리뷰에서 지적됨) — 바뀐 경우는 그 회사에
				// 실제로 아무 충격도 안 간 것과 같으니 항상 "거짓"으로 공개한다. 방향은 가짜 소문이라
				// 실제와 맞을 필요가 없어 원래 값을 그대로 둬도 된다.
				boolean genuine = !substituted && rumor.genuine();
				revealed.add(new RevealedRumor(turn, seatNumbers.get(i), companyCode, rumor.direction(), genuine));
			}
		}
		return new Reveal(script.scenario(), revealed);
	}

	@Override
	public long seed(String roomId) {
		return requireEndedState(roomId, "seed").seed();
	}

	/**
	 * 정상 종료된 판은 onGameEnd에서 상태를 안 지우고 남겨 둔다(클래스 Javadoc 참고) — 9·10a가 다 읽고
	 * 나면 10a가 이걸로 정리한다(리뷰에서 지적됨, 전엔 아무도 안 지워 서버가 떠 있는 동안 계속 쌓였다).
	 */
	@Override
	public void release(String roomId) {
		statesByRoomId.remove(roomId);
	}

	/** reveal()/seed() 둘 다 쓰는 "게임이 끝난 뒤에만" 가드. 리뷰에서 중복이 지적돼 공통 헬퍼로 뽑았다. */
	private MarketState requireEndedState(String roomId, String methodName) {
		MarketState state = requireState(roomId);
		if (!state.isEnded()) {
			throw new IllegalStateException("게임이 끝나기 전에는 " + methodName + "()을 호출할 수 없습니다: roomId=" + roomId);
		}
		return state;
	}

	private MarketState requireState(String roomId) {
		MarketState state = statesByRoomId.get(roomId);
		if (state == null) {
			throw new IllegalStateException("시작하지 않은 게임의 시장 조회: roomId=" + roomId);
		}
		return state;
	}

	private void requireRevealed(MarketState state, int turn, int week) {
		if (!state.isRevealed(turn, week)) {
			throw new IllegalStateException("아직 공개되지 않은 주차 조회: turn=" + turn + ", week=" + week);
		}
	}

	/** 방 전체 알림은 공용 {@link com.if1997.global.notification.RoomNotifications#notifyRoom}을 쓴다(#46). 자리별
	 * 알림은 아직 공용 헬퍼가 없어 직접 구현한다. */
	private void notifySeat(String roomId, int seat, String type, Object payload) {
		try {
			roomBroadcaster.toSeat(roomId, seat, type, payload);
		} catch (RuntimeException e) {
			registry.counter("notification.send.failed", "source", "market_seat").increment();
			log.warn("자리 알림 전송 실패: roomId={}, seat={}, type={}", roomId, seat, type, e);
		}
	}
}
