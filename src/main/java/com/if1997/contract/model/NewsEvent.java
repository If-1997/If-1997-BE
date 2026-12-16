package com.if1997.contract.model;

/**
 * 한 해의 뉴스 사건 서술자. 아직 문구는 없다 — 문구는 7 콘텐츠 데이터의
 * NewsTemplate을 이 서술자(target, direction, strength)로 찾아 붙인다 (후속 이슈).
 * target이 MARKET이면 targetId는 null이다. COMPANY면 회사 코드를 쓴다. SECTOR면 뜨는 업종
 * (BoomSector)의 이름("EXPORT"/"INTERNET"/"DOMESTIC")을 쓰고, 그 업종에 속한 회사 전부
 * (여러 개일 수 있다)에 영향을 준다 — PRD "대상(시장, 업종 3개, 회사 6개)", "산업 상황: 같은
 * 업종의 기업(모두)"에 해당한다.
 */
public record NewsEvent(NewsTarget target, String targetId, Direction direction, int strength) {
}
