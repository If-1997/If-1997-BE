package com.if1997.domain.result.persistence;

import com.if1997.contract.market.MarketView;
import com.if1997.contract.model.Reveal;

/** seed만 정할 수 있는 테스트용 시장. 이 테스트에서는 seed()와 release()만 쓴다. */
class StubMarketView implements MarketView {

	private long seed;
	private String releasedRoomId;

	void setSeed(long seed) {
		this.seed = seed;
	}

	String releasedRoomId() {
		return releasedRoomId;
	}

	@Override
	public long tradePrice(String roomId, String companyCode, int turn) {
		throw new UnsupportedOperationException("이 테스트에서는 쓰지 않는다.");
	}

	@Override
	public long revealedClose(String roomId, String companyCode, int turn, int week) {
		throw new UnsupportedOperationException("이 테스트에서는 쓰지 않는다.");
	}

	@Override
	public boolean isDefaulted(String roomId, String companyCode, int turn, int week) {
		throw new UnsupportedOperationException("이 테스트에서는 쓰지 않는다.");
	}

	@Override
	public Reveal reveal(String roomId) {
		throw new UnsupportedOperationException("이 테스트에서는 쓰지 않는다.");
	}

	@Override
	public long seed(String roomId) {
		return seed;
	}

	@Override
	public void release(String roomId) {
		this.releasedRoomId = roomId;
	}
}
