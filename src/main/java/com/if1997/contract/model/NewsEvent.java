package com.if1997.contract.model;

/**
 * 한 해의 뉴스 사건 서술자. 아직 문구는 없다 — 문구는 7 콘텐츠 데이터의
 * NewsTemplate을 이 서술자(target, direction, strength)로 찾아 붙인다 (후속 이슈).
 * target이 COMPANY가 아니면 targetId는 null이다.
 */
public record NewsEvent(NewsTarget target, String targetId, Direction direction, int strength) {
}
