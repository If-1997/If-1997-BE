package com.if1997.domain.game.timer;

import java.time.Instant;

/**
 * 게임 루프의 서버 타이머. 정해진 서버 시각에 작업을 한 번 실행한다.
 * 운영은 ExecutorGameTimer를 쓰고, 테스트는 시간을 직접 돌리는 가짜 구현을 넣는다.
 * 취소는 최선을 다할 뿐이라, 늦게 울린 작업은 부르는 쪽이 phaseVersion으로 걸러야 한다.
 */
public interface GameTimer {

	/** at이 이미 지났으면 되도록 바로 실행한다. */
	Scheduled schedule(Instant at, Runnable task);

	interface Scheduled {

		void cancel();
	}
}
