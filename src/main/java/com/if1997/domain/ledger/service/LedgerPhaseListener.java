package com.if1997.domain.ledger.service;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;

import io.micrometer.core.instrument.MeterRegistry;

import com.if1997.contract.event.RoomBroadcaster;
import com.if1997.contract.game.GameRoomLookup;
import com.if1997.contract.game.PhaseListener;
import com.if1997.contract.game.PhaseListenerOrder;
import com.if1997.contract.game.SnapshotPart;
import com.if1997.contract.ledger.LedgerView;
import com.if1997.contract.market.CompanyCatalog;
import com.if1997.contract.market.MarketView;
import com.if1997.contract.model.GameRules;
import com.if1997.contract.model.Phase;
import com.if1997.contract.model.Portfolio;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.Seat;
import com.if1997.contract.model.Side;
import com.if1997.contract.model.Trade;
import com.if1997.contract.room.RoomContext;
import com.if1997.domain.ledger.dto.event.WeeklyPortfolioPayload;
import com.if1997.domain.ledger.dto.response.OrderResponse;
import com.if1997.domain.ledger.dto.response.PortfolioResponse;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

/**
 * 주문·포트폴리오 (모듈 8, F8-1~F8-5). 게임 루프(4)가 방 락 안에서 PhaseListener로 부른다.
 *
 * <p>REST 요청은 gameId만 들고 오는데, gameId로 Room(RoomContext)을 찾는 공개 경로가 게임 루프·방
 * 모듈 바깥에는 없었다. 자체 캐시를 또 두면 {@link com.if1997.domain.game.service.GameRegistry}가 이미 갖고 있는
 * gameId→Room 매핑과 생명주기가 따로 노는 두 번째 캐시가 생기므로(한쪽만 정리되고 한쪽은 stale하게
 * 남는 불일치 위험, 리뷰에서 지적됨), 대신 {@link GameRoomLookup}(GameRegistry가 구현)을 그대로
 * 받아 쓴다 — gameId→RoomContext 조회의 진실은 늘 GameRegistry 하나뿐이다.
 *
 * <p>onGameEnd에서 LedgerState를 정상 종료(aborted=false)면 지우지 않는다 — 9(RankingService)의
 * onGameEnd가 이 리스너보다 늦게 불려({@link PhaseListenerOrder}의 LEDGER&lt;RANKING) 최종 순위를 계산할
 * 때 LedgerView로 이 판의 포트폴리오를 읽는데, 내가 먼저 지우면 그 조회가 비어 버린다
 * ({@link com.if1997.domain.market.service.MarketPhaseListener}의 같은 순서 의존성과 같은 이유). 중단(aborted=true)이면
 * 9가 그 경로를 안 타므로 바로 지워도 안전하다. 정상 종료된 방은 제일 마지막에 불리는 10a가 다 읽은 뒤
 * {@link #release}로 대신 정리한다({@link LedgerView#release} 참고, 리뷰에서 지적되기 전까진 아무도
 * 안 지워 서버가 떠 있는 동안 계속 쌓였다).
 */
@Service
@Order(PhaseListenerOrder.LEDGER)
public class LedgerPhaseListener implements PhaseListener, LedgerView, SnapshotPart {

	private static final Logger log = LoggerFactory.getLogger(LedgerPhaseListener.class);

	/** 초기 자산: 현금 1,000만 원, 주식 없음 (기획 의도 "초기 자산"). */
	static final long STARTING_CASH = com.if1997.contract.model.GameRules.STARTING_CASH;
	/** 한 판의 긴급 매도 횟수 (PRD). */
	static final int EMERGENCY_SELLS_PER_GAME = 3;
	static final String SNAPSHOT_KEY = "ledger";
	/** 수수료율 0.1% ({@link #feeFor}에서 씀). */
	private static final long FEE_DIVISOR = 1000L;

	private final MarketView marketView;
	private final CompanyCatalog companyCatalog;
	private final GameRoomLookup gameRoomLookup;
	private final Clock clock;
	private final RoomBroadcaster broadcaster;
	private final ConcurrentMap<String, LedgerState> statesByRoomId = new ConcurrentHashMap<>();
	private final MeterRegistry registry;

	public LedgerPhaseListener(MarketView marketView, CompanyCatalog companyCatalog, GameRoomLookup gameRoomLookup,
			Clock clock, RoomBroadcaster broadcaster, MeterRegistry registry) {
		this.marketView = marketView;
		this.companyCatalog = companyCatalog;
		this.gameRoomLookup = gameRoomLookup;
		this.clock = clock;
		this.broadcaster = broadcaster;
		this.registry = registry;
		// 0으로 미리 등록해 둔다 — 안 그러면 첫 발생이 Prometheus increase()에 안 잡힌다(AI 리뷰 지적).
		registry.counter("game.request.orphaned", "listener", "LedgerPhaseListener", "event", "phaseStart");
		registry.counter("game.request.orphaned", "listener", "LedgerPhaseListener", "event", "playbackTick");
		registry.counter("game.request.orphaned", "listener", "LedgerPhaseListener", "event", "gameEnd");
		registry.counter("notification.send.failed", "source", "ledger_seat");
	}

	/** 게임이 이미 끝났거나 시작 전인데 요청이 온 경우를 listener·event 태그로 모은다(F15-2, 이슈 #106). */
	private void orphanedRequest(String event) {
		registry.counter("game.request.orphaned", "listener", "LedgerPhaseListener", "event", event).increment();
	}

	@Override
	public void onGameStart(RoomContext room, String gameId) {
		Map<Integer, Portfolio> portfolios = new HashMap<>();
		for (Seat seat : room.seats()) {
			portfolios.put(seat.seat(), new Portfolio(STARTING_CASH, Map.of(), EMERGENCY_SELLS_PER_GAME));
		}
		statesByRoomId.put(room.roomId(), new LedgerState(gameId, portfolios));
	}

	@Override
	public void onGameStartFailed(RoomContext room) {
		statesByRoomId.remove(room.roomId());
	}

	@Override
	public void onPhaseStart(RoomContext room, int turn, Phase phase) {
		LedgerState state = statesByRoomId.get(room.roomId());
		if (state == null) {
			orphanedRequest("phaseStart");
			log.warn("시작하지 않은 게임의 단계 전환: roomId={}, turn={}, phase={}", room.roomId(), turn, phase);
			return;
		}
		state.enterPhase(turn, phase);
	}

	@Override
	public void onPlaybackTick(RoomContext room, int turn, int week) {
		LedgerState state = statesByRoomId.get(room.roomId());
		if (state == null) {
			orphanedRequest("playbackTick");
			log.warn("시작하지 않은 게임의 지켜보기 틱: roomId={}, turn={}, week={}", room.roomId(), turn, week);
			return;
		}
		if (!state.needsValuation(turn, week)) {
			return;
		}
		state.markWeek(week);
		// 뒷자리 평가가 실패해 재시도할 때 앞자리로 중복 발송되지 않도록 계산을 먼저 마친다.
		Map<Integer, WeeklyPortfolioPayload> updates = new LinkedHashMap<>();
		for (Seat seat : room.seats()) {
			PortfolioResponse value = portfolioResponseOf(room.roomId(), state.portfolioOf(seat.seat()), state);
			updates.put(seat.seat(), new WeeklyPortfolioPayload(turn, week, value.valuation(), value.totalAsset()));
		}
		state.markValued(week);
		updates.forEach((seat, payload) -> {
			try {
				broadcaster.toSeat(room.roomId(), seat, "PORTFOLIO_UPDATED", payload);
			} catch (RuntimeException e) {
				registry.counter("notification.send.failed", "source", "ledger_seat").increment();
				log.warn("주간 자산 알림 실패: roomId={}, seat={}, turn={}, week={}",
						room.roomId(), seat, turn, week, e);
			}
		});
	}

	@Override
	public void onGameEnd(RoomContext room, boolean aborted) {
		LedgerState state = statesByRoomId.get(room.roomId());
		if (state == null) {
			orphanedRequest("gameEnd");
			log.warn("시작하지 않은 게임의 종료 요청: roomId={}, aborted={}", room.roomId(), aborted);
			return;
		}
		if (aborted) {
			statesByRoomId.remove(room.roomId(), state);
		}
	}

	// ===== LedgerView (9 순위·결과, 12 스냅샷이 읽는다) =====

	@Override
	public Portfolio portfolio(String roomId, int seat) {
		LedgerState state = statesByRoomId.get(roomId);
		if (state == null) {
			return new Portfolio(0L, Map.of(), 0);
		}
		Portfolio portfolio = state.portfolioOf(seat);
		return portfolio == null ? new Portfolio(0L, Map.of(), 0) : portfolio;
	}

	@Override
	public List<Trade> trades(String roomId) {
		LedgerState state = statesByRoomId.get(roomId);
		return state == null ? List.of() : state.trades();
	}

	@Override
	public void release(String roomId) {
		statesByRoomId.remove(roomId);
	}

	// ===== SnapshotPart (12 새로고침 복구가 읽는다) =====

	@Override
	public String key() {
		return SNAPSHOT_KEY;
	}

	@Override
	public Object snapshotFor(String roomId, int seat) {
		LedgerState state = statesByRoomId.get(roomId);
		if (state == null) {
			return null;
		}
		Portfolio portfolio = state.portfolioOf(seat);
		if (portfolio == null) {
			return null;
		}
		return portfolioResponseOf(roomId, portfolio, state);
	}

	// ===== REST(OrderController)에서 쓰는 주문 처리 =====

	/** 같은 방 락 안에서 체결 여부와 응답을 함께 결정한다. HTTP 본문에는 기존 응답만 보낸다. */
	public record OrderExecution(OrderResponse response, boolean replayed) {
	}

	/**
	 * 주문 체결 (F8-1 사기, F8-2 팔기, F8-3 멱등 주문, F8-4 최대 수량).
	 * 사고팔기 단계가 아니면 PHASE_CLOSED, 이전 턴까지 부도난 회사면 COMPANY_DEFAULTED,
	 * 살 때 현금이 모자라면 INSUFFICIENT_CASH, 팔 때 보유가 모자라면 INSUFFICIENT_SHARES.
	 */
	public OrderExecution placeOrder(Principal requester, String gameId, String clientOrderId, String companyCode,
			Side side, long quantity) {
		RoomContext room = roomOf(gameId);
		return room.withLock(() -> {
			LedgerState state = stateOf(room);
			int seat = seatOf(room, requester);
			OrderResponse cached = state.processedOrder(seat, clientOrderId);
			if (cached != null) {
				return new OrderExecution(cached, true);
			}
			if (state.currentPhase() != Phase.TRADING) {
				throw new ApiException(ErrorCode.PHASE_CLOSED);
			}
			requireKnownCompany(companyCode);
			int turn = state.currentTurn();
			if (marketView.isDefaulted(room.roomId(), companyCode, turn - 1, GameRules.WEEKS_PER_TURN)) {
				throw new ApiException(ErrorCode.COMPANY_DEFAULTED);
			}
			long price = marketView.tradePrice(room.roomId(), companyCode, turn);
			long fee = feeFor(price, quantity);
			Portfolio before = state.portfolioOf(seat);
			Portfolio after = execute(before, companyCode, side, quantity, price, fee);
			state.updatePortfolio(seat, after);
			Instant now = Instant.now(clock);
			state.addTrade(new Trade(seat, turn, null, companyCode, side, Math.toIntExact(quantity), price, fee,
					false, now));
			room.recordActivity(now);

			OrderResponse response = new OrderResponse(turn, price, fee, after);
			state.rememberOrder(seat, clientOrderId, response);
			return new OrderExecution(response, false);
		});
	}

	/**
	 * 긴급 매도 (F8-6). 지켜보기(PLAYBACK) 중에만, 보유분 전부를 공개된 마지막 주봉 종가로 팔 수 있고
	 * 한 판에 {@value #EMERGENCY_SELLS_PER_GAME}번까지만 된다. 일반 매매(placeOrder)와 달리 가격·부도
	 * 기준이 "지금 턴·지금까지 공개된 주차"(revealedClose/isDefaulted(turn, week))라 전년 종가 기준인
	 * tradePrice/isDefaulted(turn-1, WEEKS_PER_TURN)를 그대로 재사용하면 안 된다.
	 */
	public OrderExecution emergencySell(Principal requester, String gameId, String clientOrderId, String companyCode) {
		RoomContext room = roomOf(gameId);
		return room.withLock(() -> {
			LedgerState state = stateOf(room);
			int seat = seatOf(room, requester);
			OrderResponse cached = state.processedEmergencySell(seat, clientOrderId, companyCode);
			if (cached != null) {
				return new OrderExecution(cached, true);
			}
			int turn = state.currentTurn();
			int week = state.currentWeek();
			if (state.currentPhase() != Phase.PLAYBACK || week < 1) {
				throw new ApiException(ErrorCode.PHASE_CLOSED);
			}
			requireKnownCompany(companyCode);
			if (marketView.isDefaulted(room.roomId(), companyCode, turn, week)) {
				throw new ApiException(ErrorCode.COMPANY_DEFAULTED);
			}
			Portfolio before = state.portfolioOf(seat);
			int owned = before.holdings().getOrDefault(companyCode, 0);
			if (owned == 0) {
				throw new ApiException(ErrorCode.INSUFFICIENT_SHARES);
			}
			if (before.emergencySellsLeft() <= 0) {
				throw new ApiException(ErrorCode.NO_EMERGENCY_SELL_LEFT);
			}
			long price = marketView.revealedClose(room.roomId(), companyCode, turn, week);
			long fee = feeFor(price, owned);
			Portfolio sold = execute(before, companyCode, Side.SELL, owned, price, fee);
			Portfolio after = new Portfolio(sold.cash(), sold.holdings(), sold.emergencySellsLeft() - 1);
			state.updatePortfolio(seat, after);
			Instant now = Instant.now(clock);
			state.addTrade(new Trade(seat, turn, week, companyCode, Side.SELL, owned, price, fee, true, now));
			room.recordActivity(now);

			OrderResponse response = new OrderResponse(turn, price, fee, after);
			state.rememberEmergencySell(seat, clientOrderId, companyCode, response);
			return new OrderExecution(response, false);
		});
	}

	/** 내 포트폴리오 조회, 평가 금액·총자산을 더해서 돌려준다 (F8-5). */
	public PortfolioResponse viewPortfolio(Principal requester, String gameId) {
		RoomContext room = roomOf(gameId);
		return room.withLock(() -> {
			LedgerState state = stateOf(room);
			int seat = seatOf(room, requester);
			Portfolio portfolio = state.portfolioOf(seat);
			return portfolioResponseOf(room.roomId(), portfolio, state);
		});
	}

	/** viewPortfolio와 snapshotFor(스냅샷 "ledger")가 같이 써서, 두 응답의 평가·총자산 계산이 어긋나지
	 * 않게 한다 (리뷰에서 지적됨 — 전에는 이 조립이 두 곳에 똑같이 복붙돼 있었다). */
	private PortfolioResponse portfolioResponseOf(String roomId, Portfolio portfolio, LedgerState state) {
		long valuation = valuationOf(roomId, portfolio, state.currentTurn(), state.currentWeek());
		return new PortfolioResponse(portfolio.cash(), portfolio.holdings(), portfolio.emergencySellsLeft(),
				valuation, Math.addExact(portfolio.cash(), valuation));
	}

	/**
	 * 부도난 회사의 보유분은 평가 금액에 넣지 않는다 (0원이라 더해도 안 바뀌지만, isDefaulted로 먼저 확인하는
	 * 관례를 그대로 따름). long 범위를 넘으면 조용히 틀린 평가액을 보여주지 않고 ArithmeticException으로
	 * 멈춘다 ({@link com.if1997.domain.ranking.service.AssetCalculator}와 같은 안전장치).
	 */
	private long valuationOf(String roomId, Portfolio portfolio, int turn, int week) {
		int priceTurn = week > 0 ? turn : turn - 1;
		int priceWeek = week > 0 ? week : GameRules.WEEKS_PER_TURN;
		long total = 0L;
		for (Map.Entry<String, Integer> holding : portfolio.holdings().entrySet()) {
			String companyCode = holding.getKey();
			if (marketView.isDefaulted(roomId, companyCode, priceTurn, priceWeek)) {
				continue;
			}
			long price = week > 0 ? marketView.revealedClose(roomId, companyCode, turn, week)
					: marketView.tradePrice(roomId, companyCode, turn);
			long value = Math.multiplyExact(price, holding.getValue().longValue());
			total = Math.addExact(total, value);
		}
		return total;
	}

	/** quantity는 항상 int 범위로 안전하게 좁혀진다 — placeOrder가 부르면 OrderController.validate가 이미
	 * 1~Integer.MAX_VALUE로 확인한 클라이언트 입력이고, emergencySell이 부르면 서버가 들고 있는 보유 수량
	 * (owned, 이미 int이고 0보다 큼을 emergencySell에서 먼저 확인)이라 둘 다 따로 검증이 필요 없다. */
	private Portfolio execute(Portfolio before, String companyCode, Side side, long quantity, long price, long fee) {
		Map<String, Integer> holdings = new HashMap<>(before.holdings());
		int intQuantity = Math.toIntExact(quantity);
		if (side == Side.BUY) {
			long cost = Math.addExact(Math.multiplyExact(price, quantity), fee);
			if (cost > before.cash()) {
				throw new ApiException(ErrorCode.INSUFFICIENT_CASH);
			}
			holdings.merge(companyCode, intQuantity, Integer::sum);
			return new Portfolio(Math.subtractExact(before.cash(), cost), holdings, before.emergencySellsLeft());
		}
		int owned = holdings.getOrDefault(companyCode, 0);
		if (intQuantity > owned) {
			throw new ApiException(ErrorCode.INSUFFICIENT_SHARES);
		}
		long proceeds = Math.subtractExact(Math.multiplyExact(price, quantity), fee);
		if (owned == intQuantity) {
			holdings.remove(companyCode);
		} else {
			holdings.put(companyCode, owned - intQuantity);
		}
		return new Portfolio(Math.addExact(before.cash(), proceeds), holdings, before.emergencySellsLeft());
	}

	/** 수수료율 0.1%를 부동소수점 없이 올림 나눗셈으로 계산한다 (AGENTS.md 절대 규칙 1). placeOrder와
	 * emergencySell이 같은 규칙을 쓰므로 한곳에 모아 둔다. */
	private long feeFor(long price, long quantity) {
		return Math.ceilDiv(Math.multiplyExact(price, quantity), FEE_DIVISOR);
	}

	private void requireKnownCompany(String companyCode) {
		if (!companyCatalog.companyCodes().contains(companyCode)) {
			throw new ApiException(ErrorCode.INVALID_REQUEST, "모르는 회사 코드입니다: " + companyCode);
		}
	}

	private RoomContext roomOf(String gameId) {
		return gameRoomLookup.roomOf(gameId)
				.orElseThrow(() -> new ApiException(ErrorCode.GAME_NOT_FOUND));
	}

	private LedgerState stateOf(RoomContext room) {
		LedgerState state = statesByRoomId.get(room.roomId());
		if (state == null) {
			throw new ApiException(ErrorCode.GAME_NOT_FOUND);
		}
		return state;
	}

	private int seatOf(RoomContext room, Principal requester) {
		String requesterKey = requester.identityKey();
		return room.seats().stream()
				.filter(seat -> seat.principal().identityKey().equals(requesterKey))
				.findFirst()
				.orElseThrow(() -> new ApiException(ErrorCode.NOT_IN_GAME))
				.seat();
	}
}
