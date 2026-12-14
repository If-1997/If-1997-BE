package com.if1997.contract;

import com.if1997.contract.model.Reveal;

/**
 * 모듈 6 시장 공개가 만든다. 시장은 방마다 따로 있으므로 모든 메서드가 roomId를 받는다.
 * turn은 1~10, week는 그 해 안의 주차 1~52다 (PhaseListener.onPlaybackTick의 week와 같다).
 */
public interface MarketView {

	/**
	 * 턴 n의 매매 가격. n-1년의 마지막 종가다. 회사가 이미 부도났으면 0을 돌려준다 — 0원에 사고팔거나
	 * 이 값으로 나누면 안 되므로, 호출하는 쪽(8)은 주문을 처리하기 전에 {@link #isDefaulted}로
	 * 먼저 부도 여부를 확인해야 한다.
	 */
	long tradePrice(String roomId, String companyCode, int turn);

	/** 공개된 주까지만 돌려준다. */
	long revealedClose(String roomId, String companyCode, int turn, int week);

	boolean isDefaulted(String roomId, String companyCode, int turn, int week);

	/** 경제 시나리오와 소문 진위. 게임이 끝난 뒤에만 부른다 (S2). */
	Reveal reveal(String roomId);

	/** 이 판의 주가 엔진 seed. 10a가 games.seed 저장용으로만 쓴다. reveal()과 같은 가드 — 게임이 끝난 뒤에만 부른다. */
	long seed(String roomId);
}
