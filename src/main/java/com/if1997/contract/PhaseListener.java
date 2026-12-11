package com.if1997.contract;

import com.if1997.contract.model.Phase;

/** 모듈 4 게임 루프가 부르고, 6·8·9·10a가 구현한다. 호출 순서는 6 → 8 → 9 → 10a. */
public interface PhaseListener {

	void onGameStart(RoomContext room, String gameId);

	void onPhaseStart(RoomContext room, int turn, Phase phase);

	/** 약 0.48초마다 부른다. */
	void onPlaybackTick(RoomContext room, int turn, int week);

	void onGameEnd(RoomContext room, boolean aborted);
}
