package com.if1997.contract.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SeatTest {

	private Seat seat() {
		Principal principal = new Principal(PrincipalType.GUEST, "guest-1", "손님");
		return new Seat(0, principal, "손님", Instant.EPOCH);
	}

	@Test
	@DisplayName("만들어지면 connected는 true다")
	void startsConnected() {
		assertThat(seat().connected()).isTrue();
	}

	@Test
	@DisplayName("markConnected는 connected 값을 그대로 바꾼다")
	void markConnectedChangesTheConnectedFlag() {
		Seat seat = seat();

		seat.markConnected(false);
		assertThat(seat.connected()).isFalse();

		seat.markConnected(true);
		assertThat(seat.connected()).isTrue();
	}
}
