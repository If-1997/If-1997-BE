package com.if1997.contract.fake;

import java.util.List;
import java.util.Map;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import com.if1997.contract.LedgerView;
import com.if1997.contract.model.Portfolio;
import com.if1997.contract.model.Trade;

/** 모듈 8 주문·포트폴리오의 가짜 구현. 현금도 주식도 없는 빈 포트폴리오를 돌려준다. */
@Component
@Profile("fake")
public class EmptyLedgerView implements LedgerView {

	/** 긴급 매도는 게임당 3번이다 (PRD "게임 중 메모리 상태"). */
	static final int EMERGENCY_SELLS = 3;

	@Override
	public Portfolio portfolio(String roomId, int seat) {
		return new Portfolio(0L, Map.of(), EMERGENCY_SELLS);
	}

	@Override
	public List<Trade> trades(String roomId) {
		return List.of();
	}
}
