package com.if1997.contract;

/**
 * 모듈 6 시장 공개가 만든다.
 * 게임이 끝난 뒤에만 보이는 reveal()은 Reveal 타입이 정해지면 추가한다.
 */
public interface MarketView {

	/** 턴 n의 매매 가격. n-1년의 마지막 종가다. */
	long tradePrice(String companyCode, int turn);

	/** 공개된 주까지만 돌려준다. */
	long revealedClose(String companyCode, int turn, int week);

	boolean isDefaulted(String companyCode, int turn, int week);
}
