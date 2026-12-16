package com.if1997.domain.ledger.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.if1997.contract.model.Phase;
import com.if1997.contract.model.Portfolio;
import com.if1997.contract.model.Trade;
import com.if1997.domain.ledger.dto.response.OrderResponse;

/**
 * 방 하나의 장부 (PRD "게임 중 메모리 상태"의 LedgerState). 모든 읽기·쓰기는 게임 루프(4)가 쥐는
 * 방 락(RoomContext.withLock) 안에서만 일어난다 — PhaseListener 콜백과 REST 요청 처리(LedgerPhaseListener)
 * 모두 그 락 안에서 이 상태를 다루므로 필드에 따로 동시성 장치를 두지 않는다.
 */
class LedgerState {

	private final String gameId;
	private final Map<Integer, Portfolio> portfolios;
	private final List<Trade> trades = new ArrayList<>();
	/** 반영한 주문의 캐시된 응답. "자리:clientOrderId" 모양이라 다른 사람의 요청 ID와 겹치지 않는다 (F8-3). */
	private final Map<String, OrderResponse> processedOrders = new HashMap<>();
	/** 긴급 매도 전용 멱등 캐시. processedOrders와 맵 자체를 분리해서, clientOrderId 문자열에
	 * 어떤 값이 와도(예: 접두사를 흉내 낸 값) 일반 주문과 긴급 매도의 캐시가 절대 섞이지 않는다. */
	private final Map<String, OrderResponse> processedEmergencySells = new HashMap<>();
	private int currentTurn;
	private Phase currentPhase;
	/** PLAYBACK 중 공개된 가장 최근 주차. phase가 바뀔 때마다(NEWS/TRADING/PLAYBACK 전환) 0으로 리셋된다. */
	private int currentWeek;
	/** 공개 시점과 평가 완료 시점은 다르다. 평가 실패 시 같은 주차를 다시 처리할 수 있어야 한다. */
	private int lastValuedWeek;

	LedgerState(String gameId, Map<Integer, Portfolio> portfolios) {
		this.gameId = gameId;
		this.portfolios = portfolios;
	}

	String gameId() {
		return gameId;
	}

	Portfolio portfolioOf(int seat) {
		return portfolios.get(seat);
	}

	void updatePortfolio(int seat, Portfolio portfolio) {
		portfolios.put(seat, portfolio);
	}

	List<Trade> trades() {
		return List.copyOf(trades);
	}

	void addTrade(Trade trade) {
		trades.add(trade);
	}

	void enterPhase(int turn, Phase phase) {
		this.currentTurn = turn;
		this.currentPhase = phase;
		this.currentWeek = 0;
		this.lastValuedWeek = 0;
	}

	int currentTurn() {
		return currentTurn;
	}

	Phase currentPhase() {
		return currentPhase;
	}

	boolean needsValuation(int turn, int week) {
		return currentTurn == turn && currentPhase == Phase.PLAYBACK && week > lastValuedWeek;
	}

	void markValued(int week) {
		lastValuedWeek = week;
	}

	void markWeek(int week) {
		this.currentWeek = week;
	}

	int currentWeek() {
		return currentWeek;
	}

	OrderResponse processedOrder(int seat, String clientOrderId) {
		return processedOrders.get(key(seat, clientOrderId));
	}

	void rememberOrder(int seat, String clientOrderId, OrderResponse response) {
		processedOrders.put(key(seat, clientOrderId), response);
	}

	/**
	 * companyCode까지 키에 넣는다 — placeOrder와 달리 emergencySell은 side·quantity가 없어서 clientOrderId
	 * 하나로 "무엇을 팔지"까지 정해지는데, companyCode가 키에 없으면 클라이언트가 실수로 같은
	 * clientOrderId를 다른 회사에 재사용했을 때 엉뚱한 회사의 캐시된 응답을 그대로 돌려주게 된다.
	 */
	OrderResponse processedEmergencySell(int seat, String clientOrderId, String companyCode) {
		return processedEmergencySells.get(key(seat, clientOrderId) + ":" + companyCode);
	}

	void rememberEmergencySell(int seat, String clientOrderId, String companyCode, OrderResponse response) {
		processedEmergencySells.put(key(seat, clientOrderId) + ":" + companyCode, response);
	}

	private String key(int seat, String clientOrderId) {
		return seat + ":" + clientOrderId;
	}
}
