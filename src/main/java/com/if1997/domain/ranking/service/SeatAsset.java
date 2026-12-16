package com.if1997.domain.ranking.service;

/** 순위를 매기기 전 한 자리의 현금과 자산(원). */
record SeatAsset(int seat, String nickname, long cash, long asset) {
}
