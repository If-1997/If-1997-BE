package com.if1997.ledger;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import com.if1997.contract.MarketView;
import com.if1997.contract.model.Reveal;

/** 고정 가격·부도 여부를 마음대로 정할 수 있는 테스트용 시장. */
class StubMarketView implements MarketView {

	private final Map<String, Long> prices = new HashMap<>();
	private final Map<String, Long> revealedCloses = new HashMap<>();
	private final Set<String> defaultedCompanies = new HashSet<>();

	void setPrice(String companyCode, long price) {
		prices.put(companyCode, price);
	}

	void setRevealedClose(String companyCode, long price) {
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
		if (defaultedCompanies.contains(companyCode)) {
			return 0L;
		}
		return revealedCloses.getOrDefault(companyCode, prices.getOrDefault(companyCode, 0L));
	}

	@Override
	public boolean isDefaulted(String roomId, String companyCode, int turn, int week) {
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
