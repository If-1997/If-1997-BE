package com.if1997.contract.model;

/**
 * 방마다 뽑히는 경제 시나리오 (PRD "평행 역사", G2).
 * 게임이 끝난 뒤에만 공개된다. games 테이블의 crisis/recovery/boom_sector 컬럼과 1:1로 대응한다.
 */
public record Scenario(CrisisSeverity crisis, RecoverySpeed recovery, BoomSector boomSector) {
}
