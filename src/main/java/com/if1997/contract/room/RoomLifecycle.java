package com.if1997.contract.room;

/** 조회한 방의 잠금을 유지한 채 호출한다. */
public interface RoomLifecycle {
	void markPlaying(RoomContext room);
	void finishGame(RoomContext room);
	void abortPlayback(RoomContext room);
}
