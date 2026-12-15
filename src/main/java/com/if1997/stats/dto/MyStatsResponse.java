package com.if1997.stats.dto;

import java.util.List;

/**
 * 내 기록 (PRD GET /me/stats, F10b-1). 요청한 모드에서 끝까지 마친 판만 센다.
 * wins는 1등으로 끝낸 판 수이고 공동 1등도 센다. 한 판도 없으면 bestAsset은 null이고 recent는 비어 있다.
 * recent는 최근에 끝난 판부터 최대 10개다.
 */
public record MyStatsResponse(long plays, long wins, Long bestAsset, List<RecentGameEntry> recent) {
}
