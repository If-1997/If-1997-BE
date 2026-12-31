package com.if1997.domain.ledger.service;

import java.util.HashMap;
import java.util.Map;

import com.if1997.contract.model.Portfolio;
import com.if1997.contract.model.Side;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

/** 체결 계산만 담당한다. 주문 중복 검사와 장부 반영은 방 락 안에서 수행한다. */
final class TradeSettlement {
	private static final long FEE_DIVISOR = 1000L;

	private TradeSettlement() {
	}

	/** quantity는 항상 int 범위로 안전하게 좁혀진다 — placeOrder가 부르면 OrderController.validate가 이미
	 * 1~Integer.MAX_VALUE로 확인한 클라이언트 입력이고, emergencySell이 부르면 서버가 들고 있는 보유 수량
	 * (owned, 이미 int이고 0보다 큼을 emergencySell에서 먼저 확인)이라 둘 다 따로 검증이 필요 없다. */
	static Portfolio execute(Portfolio before, String companyCode, Side side, long quantity, long price, long fee) {
		Map<String, Integer> holdings = new HashMap<>(before.holdings());
		int intQuantity = Math.toIntExact(quantity);
		if (side == Side.BUY) {
			long cost = Math.addExact(Math.multiplyExact(price, quantity), fee);
			if (cost > before.cash()) {
				throw new ApiException(ErrorCode.INSUFFICIENT_CASH);
			}
			holdings.merge(companyCode, intQuantity, Integer::sum);
			return new Portfolio(Math.subtractExact(before.cash(), cost), holdings, before.emergencySellsLeft());
		}
		int owned = holdings.getOrDefault(companyCode, 0);
		if (intQuantity > owned) {
			throw new ApiException(ErrorCode.INSUFFICIENT_SHARES);
		}
		long proceeds = Math.subtractExact(Math.multiplyExact(price, quantity), fee);
		if (owned == intQuantity) {
			holdings.remove(companyCode);
		} else {
			holdings.put(companyCode, owned - intQuantity);
		}
		return new Portfolio(Math.addExact(before.cash(), proceeds), holdings, before.emergencySellsLeft());
	}

	/** 수수료율 0.1%를 부동소수점 없이 올림 나눗셈으로 계산한다 (AGENTS.md 절대 규칙 1). placeOrder와
	 * emergencySell이 같은 규칙을 쓰므로 한곳에 모아 둔다. */
	static long feeFor(long price, long quantity) {
		return Math.ceilDiv(Math.multiplyExact(price, quantity), FEE_DIVISOR);
	}
}
