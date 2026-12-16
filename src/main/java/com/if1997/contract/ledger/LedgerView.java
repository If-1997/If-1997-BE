package com.if1997.contract.ledger;

import java.util.List;

import com.if1997.contract.model.Portfolio;
import com.if1997.contract.model.Trade;

/** 모듈 8 주문·포트폴리오가 만든다. 장부는 방마다 따로 있으므로 모든 메서드가 roomId를 받는다. */
public interface LedgerView {

	Portfolio portfolio(String roomId, int seat);

	List<Trade> trades(String roomId);

	/**
	 * 이 방의 장부 상태를 정리한다. 정상 종료된 판은 9(순위·결과)·10a가 다 읽을 때까지(onGameEnd 호출
	 * 순서 6→8→9→10a) 상태를 남겨 두는데, 제일 마지막인 10a가 다 읽고 나면 아무도 더 안 읽으므로 10a가
	 * 이걸로 정리한다. 중단(aborted)된 판은 이미 각자 onGameEnd에서 스스로 정리하므로 비워 둔 방에
	 * 불러도 그냥 아무 일도 안 한다.
	 */
	void release(String roomId);
}
