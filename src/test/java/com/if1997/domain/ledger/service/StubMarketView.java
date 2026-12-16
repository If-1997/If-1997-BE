package com.if1997.domain.ledger.service;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import com.if1997.contract.market.MarketView;
import com.if1997.contract.model.Reveal;

/** 고정 가격·부도 여부를 마음대로 정할 수 있는 테스트용 시장. */
public class StubMarketView implements MarketView {

	/** 호출부가 실제로 어떤 (turn, week)로 물어봤는지 테스트에서 확인할 수 있게 기록해 둔다. */
	record Call(int turn, int week) {
	}

	private final Map<String, Long> prices = new HashMap<>();
	private final Map<String, Long> revealedCloses = new HashMap<>();
	private final Set<String> defaultedCompanies = new HashSet<>();
	private Call lastRevealedCloseCall;
	private Call lastIsDefaultedCall;

	Call lastRevealedCloseCall() {
		return lastRevealedCloseCall;
	}

	Call lastIsDefaultedCall() {
		return lastIsDefaultedCall;
	}

	public void setPrice(String companyCode, long price) {
		prices.put(companyCode, price);
	}

	public void setRevealedClose(String companyCode, long price) {
		revealedCloses.put(companyCode, price);
	}

	void setDefaulted(String companyCode) {
		defaultedCompanies.add(companyCode);
	}

	@Override
	public long tradePrice(String roomId, String companyCode, int turn) {
		return defaultedCompanies.contains(companyCode) ? 0L : prices.getOrDefault(companyCode, 0L);
	}

	@Override
	public long revealedClose(String roomId, String companyCode, int turn, int week) {
		lastRevealedCloseCall = new Call(turn, week);
		if (defaultedCompanies.contains(companyCode)) {
			return 0L;
		}
		return revealedCloses.getOrDefault(companyCode, prices.getOrDefault(companyCode, 0L));
	}

	@Override
	public boolean isDefaulted(String roomId, String companyCode, int turn, int week) {
		lastIsDefaultedCall = new Call(turn, week);
		return defaultedCompanies.contains(companyCode);
	}

	@Override
	public Reveal reveal(String roomId) {
		throw new UnsupportedOperationException("이 테스트에서는 쓰지 않는다.");
	}

	@Override
	public long seed(String roomId) {
		throw new UnsupportedOperationException("이 테스트에서는 쓰지 않는다.");
	}

	@Override
	public void release(String roomId) {
	}
}
