package com.if1997.domain.ranking.service;

import java.util.Map;
import java.util.function.ToLongFunction;

import com.if1997.contract.model.Portfolio;

/** 자산 = 현금 + 보유 주식 × 평가 가격 (G8). 다른 항목은 더하지 않는다. */
final class AssetCalculator {

	private AssetCalculator() {
	}

	/**
	 * priceOf는 회사 코드의 평가 가격(원)을 돌려준다. 부도 종목은 0원을 돌려주면 된다.
	 * long 범위를 넘으면 조용히 틀린 순위를 내지 않고 ArithmeticException으로 멈춘다.
	 */
	static long assetOf(Portfolio portfolio, ToLongFunction<String> priceOf) {
		long asset = portfolio.cash();
		for (Map.Entry<String, Integer> holding : portfolio.holdings().entrySet()) {
			long value = Math.multiplyExact(holding.getValue().longValue(), priceOf.applyAsLong(holding.getKey()));
			asset = Math.addExact(asset, value);
		}
		return asset;
	}
}
