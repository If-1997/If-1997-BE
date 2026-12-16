package com.if1997.contract.game;

import com.if1997.contract.model.Phase;
import com.if1997.contract.room.RoomContext;

/** 모듈 4 게임 루프가 부르고, 6·8·9·10a가 구현한다. 호출 순서는 6 → 8 → 9 → 10a. */
public interface PhaseListener {

	void onGameStart(RoomContext room, String gameId);

	/** 시작을 확정하기 전에 실패한 경우에만 호출한다. 생성한 상태만 해제하고 중단 기록은 남기지 않는다. */
	default void onGameStartFailed(RoomContext room) {
	}

	void onPhaseStart(RoomContext room, int turn, Phase phase);

	/** 약 0.48초마다 부른다. */
	void onPlaybackTick(RoomContext room, int turn, int week);

	void onGameEnd(RoomContext room, boolean aborted);
}
