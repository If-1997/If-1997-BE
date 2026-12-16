package com.if1997.domain.stats.dto.response;

import java.math.BigDecimal;
import java.util.List;

import com.if1997.contract.model.GameMode;

/** 통계는 요청한 모드의 모든 완료 판 기준. SINGLE에서는 승리 수와 승률을 제공하지 않는다. */
public record MyStatsResponse(GameMode mode, int page, int size, long totalPages, long plays,
		Long bestAsset, BigDecimal averageReturn, Long wins, BigDecimal winRate, List<RecentGameEntry> records) {
}
