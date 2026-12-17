package com.if1997.domain.result.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.contract.model.Seat;
import com.if1997.contract.room.RoomContext;

class PendingGameResultsTest {
	private final RoomContext room = mock(RoomContext.class);

	private ResultPersistenceListener listener(Executor executor) {
		when(room.roomId()).thenReturn("room");
		when(room.mode()).thenReturn(GameMode.MULTI);
		var user = new Principal(PrincipalType.USER, "7", "저장회원");
		var guest = new Principal(PrincipalType.GUEST, "8", "게임손님");
		when(room.seats()).thenReturn(List.of(new Seat(0, user, user.nickname(), Instant.EPOCH),
				new Seat(1, guest, guest.nickname(), Instant.EPOCH)));
		return new ResultPersistenceListener(new StubGameResultView(), new StubMarketView(), new StubLedgerView(),
				new RecordingGameRecordWriter(), Clock.systemUTC(), executor, new SimpleMeterRegistry());
	}

	@Test
	@DisplayName("여러 판의 저장이 역순으로 끝나도 마지막 판까지 회원의 통합을 보류한다")
	void holdsUntilEveryGameCompletes() {
		var queue = new ArrayList<Runnable>();
		var listener = listener(queue::add);
		for (String id : List.of("first", "second")) {
			listener.onGameStart(room, id);
			assertThat(listener.hasPending("7")).isTrue();
			assertThat(listener.hasPending("8")).isFalse();
			listener.onGameEnd(room, true);
		}
		assertThat(queue).hasSize(2);
		queue.getLast().run();
		assertThat(listener.hasPending("7")).isTrue();
		queue.getFirst().run();
		assertThat(listener.hasPending("7")).isFalse();
	}

	@Test
	@DisplayName("시작 취소, 결과 누락, 실행기 거절 시 회원의 저장 대기 상태를 해제한다")
	void releasesOnFailureAndSkippedSave() {
		var listener = listener(task -> { throw new RejectedExecutionException(); });
		listener.onGameStart(room, "cancelled");
		listener.onGameStartFailed(room);
		assertThat(listener.hasPending("7")).isFalse();
		listener.onGameStart(room, "missing");
		listener.onGameEnd(room, false);
		assertThat(listener.hasPending("7")).isFalse();
		listener.onGameStart(room, "rejected");
		assertThatThrownBy(() -> listener.onGameEnd(room, true)).isInstanceOf(RejectedExecutionException.class);
		assertThat(listener.hasPending("7")).isFalse();
	}
}
