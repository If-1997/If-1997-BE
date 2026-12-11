package com.if1997.contract.model;

/**
 * 한 자리가 받는 비밀 소문 서술자. 아직 문구는 없다 (후속 이슈에서 RumorTemplate과 매칭).
 * genuine은 결과 공개 전까지 클라이언트로 보내면 안 된다 (S2).
 */
public record RumorEvent(String companyCode, Direction direction, boolean genuine) {
}
