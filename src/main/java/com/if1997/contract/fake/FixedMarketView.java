package com.if1997.contract.fake;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import com.if1997.contract.MarketView;

/** 모듈 6 시장 공개의 가짜 구현. 어느 회사든 어느 때든 같은 가격이고 부도는 없다. */
@Component
@Profile("fake")
public class FixedMarketView implements MarketView {

	public static final long FIXED_PRICE = 10_000L;

	@Override
	public long tradePrice(String companyCode, int turn) {
		return FIXED_PRICE;
	}

	@Override
	public long revealedClose(String companyCode, int turn, int week) {
		return FIXED_PRICE;
	}

	@Override
	public boolean isDefaulted(String companyCode, int turn, int week) {
		return false;
	}
}
