package com.if1997.contract.room;

/** 조회한 방의 잠금을 유지한 채 호출한다. */
public interface RoomLifecycle {
	void markPlaying(RoomContext room);
	/** 배정을 먼저 풀고 결산 알림과 저장 준비가 끝난 뒤 멀티 방을 닫는다. */
	void finishGame(RoomContext room, Runnable settle);
	void abortPlayback(RoomContext room);
}
