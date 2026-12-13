package com.if1997.ledger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.if1997.contract.model.Phase;
import com.if1997.contract.model.Portfolio;
import com.if1997.contract.model.Trade;
import com.if1997.ledger.dto.OrderResponse;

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
	private int currentTurn;
	private Phase currentPhase;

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
	}

	int currentTurn() {
		return currentTurn;
	}

	Phase currentPhase() {
		return currentPhase;
	}

	OrderResponse processedOrder(int seat, String clientOrderId) {
		return processedOrders.get(seat + ":" + clientOrderId);
	}

	void rememberOrder(int seat, String clientOrderId, OrderResponse response) {
		processedOrders.put(seat + ":" + clientOrderId, response);
	}
}
