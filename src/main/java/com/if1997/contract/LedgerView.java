package com.if1997.contract;

import java.util.List;

import com.if1997.contract.model.Portfolio;
import com.if1997.contract.model.Trade;

/** 모듈 8 주문·포트폴리오가 만든다. */
public interface LedgerView {

	Portfolio portfolio(int seat);

	List<Trade> trades();
}
