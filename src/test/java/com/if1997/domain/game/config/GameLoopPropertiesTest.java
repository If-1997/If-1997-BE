package com.if1997.domain.game.config;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.Test;

class GameLoopPropertiesTest {

	@Test
	void 단계_시간이_0이거나_음수면_서버가_뜨지_않게_거절한다() {
		Duration ok = Duration.ofSeconds(1);

		assertThatThrownBy(() -> new GameLoopProperties(Duration.ZERO, ok, ok))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new GameLoopProperties(ok, Duration.ofSeconds(-1), ok))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new GameLoopProperties(ok, ok, null))
				.isInstanceOf(IllegalArgumentException.class);
	}
}
