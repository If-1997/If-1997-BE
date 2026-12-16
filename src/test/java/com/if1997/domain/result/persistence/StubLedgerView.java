package com.if1997.domain.result.persistence;

import java.util.List;

import com.if1997.contract.ledger.LedgerView;
import com.if1997.contract.model.Portfolio;
import com.if1997.contract.model.Trade;

/** trades만 정할 수 있는 테스트용 장부. 이 테스트에서는 trades()와 release()만 쓴다. */
class StubLedgerView implements LedgerView {

	private List<Trade> trades = List.of();
	private String releasedRoomId;

	void setTrades(List<Trade> trades) {
		this.trades = trades;
	}

	String releasedRoomId() {
		return releasedRoomId;
	}

	@Override
	public Portfolio portfolio(String roomId, int seat) {
		throw new UnsupportedOperationException("이 테스트에서는 쓰지 않는다.");
	}

	@Override
	public List<Trade> trades(String roomId) {
		return trades;
	}

	@Override
	public void release(String roomId) {
		this.releasedRoomId = roomId;
	}
}
