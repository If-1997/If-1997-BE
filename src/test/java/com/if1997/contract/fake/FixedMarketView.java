package com.if1997.contract.fake;

import java.util.List;

import com.if1997.contract.market.MarketView;
import com.if1997.contract.model.BoomSector;
import com.if1997.contract.model.CrisisSeverity;
import com.if1997.contract.model.RecoverySpeed;
import com.if1997.contract.model.Reveal;
import com.if1997.contract.model.Scenario;

/**
 * 모듈 6 시장 공개의 가짜 구현. 어느 방이든 어느 회사든 어느 때든 같은 가격이고 부도는 없다.
 * 결과 공개는 FixedGameScriptGenerator와 같은 시나리오에 소문은 없다.
 * 테스트에서 직접 만들어 쓴다.
 */
public class FixedMarketView implements MarketView {

	public static final long FIXED_PRICE = 10_000L;
	public static final Scenario FIXED_SCENARIO =
			new Scenario(CrisisSeverity.NORMAL, RecoverySpeed.FAST, BoomSector.EXPORT);

	@Override
	public long tradePrice(String roomId, String companyCode, int turn) {
		return FIXED_PRICE;
	}

	@Override
	public long revealedClose(String roomId, String companyCode, int turn, int week) {
		return FIXED_PRICE;
	}

	@Override
	public boolean isDefaulted(String roomId, String companyCode, int turn, int week) {
		return false;
	}

	@Override
	public Reveal reveal(String roomId) {
		return new Reveal(FIXED_SCENARIO, List.of());
	}

	@Override
	public long seed(String roomId) {
		return 0L;
	}

	@Override
	public void release(String roomId) {
	}
}
