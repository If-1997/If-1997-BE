package com.if1997.domain.ranking.service;

/** 순위가 매겨진 한 자리. rank는 1부터 시작하는 밀집 순위다. */
public record RankedSeat(int seat, String nickname, long cash, long asset, int rank) {
}
