package com.if1997.domain.game.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * if1997.game.* 설정. 단계별 시간이다 (기획 의도 6장 "턴 시간").
 * 플레이 테스트하면서 바꾸도록 설정값으로 뺐다. 혼자 하기의 사고팔기는 이 값과 상관없이 시간 제한이 없다.
 */
@ConfigurationProperties(prefix = "if1997.game")
public record GameLoopProperties(
		@DefaultValue("15s") Duration newsDuration,
		@DefaultValue("50s") Duration tradingDuration,
		@DefaultValue("25s") Duration playbackDuration) {

	public GameLoopProperties {
		requirePositive("news-duration", newsDuration);
		requirePositive("trading-duration", tradingDuration);
		requirePositive("playback-duration", playbackDuration);
	}

	private static void requirePositive(String name, Duration duration) {
		if (duration == null || duration.isZero() || duration.isNegative()) {
			throw new IllegalArgumentException("if1997.game." + name + "는 0보다 커야 합니다: " + duration);
		}
	}
}
