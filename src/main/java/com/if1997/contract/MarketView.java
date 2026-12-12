package com.if1997.contract;

import com.if1997.contract.model.Reveal;

/**
 * 모듈 6 시장 공개가 만든다. 시장은 방마다 따로 있으므로 모든 메서드가 roomId를 받는다.
 * turn은 1~10, week는 그 해 안의 주차 1~52다 (PhaseListener.onPlaybackTick의 week와 같다).
 */
public interface MarketView {

	/** 턴 n의 매매 가격. n-1년의 마지막 종가다. */
	long tradePrice(String roomId, String companyCode, int turn);

	/** 공개된 주까지만 돌려준다. */
	long revealedClose(String roomId, String companyCode, int turn, int week);

	boolean isDefaulted(String roomId, String companyCode, int turn, int week);

	/** 경제 시나리오와 소문 진위. 게임이 끝난 뒤에만 부른다 (S2). */
	Reveal reveal(String roomId);
}
