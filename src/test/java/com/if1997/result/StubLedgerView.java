package com.if1997.result;

import java.util.List;

import com.if1997.contract.LedgerView;
import com.if1997.contract.model.Portfolio;
import com.if1997.contract.model.Trade;

/** trades만 정할 수 있는 테스트용 장부. 이 테스트에서는 trades()만 쓴다. */
class StubLedgerView implements LedgerView {

	private List<Trade> trades = List.of();

	void setTrades(List<Trade> trades) {
		this.trades = trades;
	}

	@Override
	public Portfolio portfolio(String roomId, int seat) {
		throw new UnsupportedOperationException("이 테스트에서는 쓰지 않는다.");
	}

	@Override
	public List<Trade> trades(String roomId) {
		return trades;
	}
}
