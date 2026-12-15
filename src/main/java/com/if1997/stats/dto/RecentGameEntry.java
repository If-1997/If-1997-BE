package com.if1997.stats.dto;

import java.math.BigDecimal;

import com.if1997.contract.model.Outcome;

/** 내 기록의 한 판. finishedAt은 그 판이 끝난 시각(epoch 밀리초)이다. */
public record RecentGameEntry(String gameId, long finishedAt, long finalAsset, long profit,
		BigDecimal returnRate, Integer rank, Outcome outcome) {
}
