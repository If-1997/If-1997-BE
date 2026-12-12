package com.if1997.contract.model;

/**
 * 주봉 1개 (PRD "게임 중 메모리 상태"). 가격은 모두 원 단위 long이다.
 * week는 1~520의 전체 인덱스다. 턴·연도 안의 주차로 바꾸려면
 * turn = ((week - 1) / 52) + 1, localWeek = ((week - 1) % 52) + 1 을 쓴다.
 */
public record Candle(int week, long open, long high, long low, long close) {
}
