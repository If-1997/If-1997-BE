package com.if1997.contract.model;

/**
 * 결과 공개 때 보이는 소문 하나. 몇 턴에 어느 자리가 받았는지와 진짜였는지를 담는다.
 * 자리 번호는 비어 있을 수 있어서(대기실에서 나간 자리) 목록 순서가 아니라 seat로 적는다.
 */
public record RevealedRumor(int turn, int seat, String companyCode, Direction direction, boolean genuine) {
}
