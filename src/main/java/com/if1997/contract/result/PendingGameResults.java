package com.if1997.contract.result;

/** 방 배정 해제 후에도 비동기 저장이 끝날 때까지 회원 통합을 보류한다. */
public interface PendingGameResults {
	boolean hasPending(String memberId);
}
