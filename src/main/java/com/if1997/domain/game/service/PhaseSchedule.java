package com.if1997.domain.game.service;

import java.time.Duration;
import java.time.Instant;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.GameRules;
import com.if1997.contract.model.Phase;
import com.if1997.domain.game.config.GameLoopProperties;
import com.if1997.domain.game.timer.GameTimer;

/** 단계와 주봉의 절대 시각을 계산한다. 한 판마다 예약 하나만 유지한다. */
record PhaseSchedule(GameTimer timer, GameLoopProperties properties) {

	static final class Pending {
		private GameTimer.Scheduled task;

		void replace(GameTimer.Scheduled next) {
			cancel();
			task = next;
		}

		void cancel() {
			if (task != null) {
				task.cancel();
				task = null;
			}
		}
	}

	/** 혼자 하기의 뉴스와 매매에는 타이머가 없다. */
	Duration durationOf(Phase phase, GameMode mode) {
		return switch (phase) {
			case NEWS -> mode == GameMode.SINGLE ? null : properties.newsDuration();
			case TRADING -> mode == GameMode.SINGLE ? null : properties.tradingDuration();
			case PLAYBACK -> properties.playbackDuration();
		};
	}

	void at(GameLoopState state, Instant deadline, Runnable action) {
		state.pending.replace(timer.schedule(deadline, action));
	}

	void tick(GameLoopState state, int week, Runnable action) {
		Instant deadline = state.phaseStartedAt()
				.plus(properties.playbackDuration().dividedBy(state.speed())
						.multipliedBy(week).dividedBy(GameRules.WEEKS_PER_TURN));
		at(state, state.nextTickAt(deadline), action);
	}
}
