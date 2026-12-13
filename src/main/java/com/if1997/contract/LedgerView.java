package com.if1997.contract;

import java.util.List;

import com.if1997.contract.model.Portfolio;
import com.if1997.contract.model.Trade;

/** 모듈 8 주문·포트폴리오가 만든다. 장부는 방마다 따로 있으므로 모든 메서드가 roomId를 받는다. */
public interface LedgerView {

	Portfolio portfolio(String roomId, int seat);

	List<Trade> trades(String roomId);
}
