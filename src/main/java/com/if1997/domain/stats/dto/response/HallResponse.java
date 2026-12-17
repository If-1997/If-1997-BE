package com.if1997.domain.stats.dto.response;

import java.math.BigDecimal;
import java.util.List;

public record HallResponse(String period, String month, String currentMonth, long participants,
		List<Entry> entries, Entry mine, BigDecimal topPercent, boolean member) {

	public record Entry(long rank, String nickname, long bestAsset, BigDecimal returnRate, long achievedAt) {
	}
}
