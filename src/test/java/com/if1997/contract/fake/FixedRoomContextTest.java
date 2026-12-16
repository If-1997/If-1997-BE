package com.if1997.contract.fake;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import org.junit.jupiter.api.Test;

class FixedRoomContextTest {

	private static final Instant NOW = Instant.parse("2026-12-11T06:00:00Z");

	@Test
	void recordActivity로_받은_시각을_남긴다() {
		FixedRoomContext room = FixedRoomContext.twoPlayers();

		room.withLock(() -> {
			room.recordActivity(NOW);
			return null;
		});

		assertThat(room.lastActivityAt()).isEqualTo(NOW);
	}

	@Test
	void recordActivity를_withLock_밖에서_부르면_실패한다() {
		FixedRoomContext room = FixedRoomContext.twoPlayers();

		assertThatThrownBy(() -> room.recordActivity(NOW)).isInstanceOf(IllegalStateException.class);
		assertThat(room.lastActivityAt()).isNull();
	}
}
