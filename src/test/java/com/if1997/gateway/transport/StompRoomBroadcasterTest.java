package com.if1997.gateway.transport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.room.service.Room;
import com.if1997.domain.room.service.RoomRegistry;
import com.if1997.domain.room.service.RoomService;
import com.if1997.domain.room.invite.RandomInviteCodeGenerator;
import com.if1997.gateway.dto.event.EventEnvelope;

class StompRoomBroadcasterTest {

	private static final Instant START = Instant.parse("2026-12-14T00:00:00Z");
	private static final Principal HOST = new Principal(PrincipalType.GUEST, "host-id", "방장");
	private static final String ROOM_ID = "room-1";

	private SimpMessagingTemplate template;
	private RoomRegistry roomRegistry;
	private MutableClock clock;
	private StompRoomBroadcaster broadcaster;

	@BeforeEach
	void setUp() {
		template = mock(SimpMessagingTemplate.class);
		roomRegistry = new RoomRegistry();
		clock = new MutableClock(START);
		broadcaster = new StompRoomBroadcaster(template, roomRegistry, clock, new SimpleMeterRegistry());
		roomRegistry.save(Room.create(ROOM_ID, "ABC234", GameMode.SINGLE, HOST, START, 1));
	}

	@Test
	@DisplayName("방 전체 이벤트는 /topic/rooms/{roomId}로 가고 번호가 1부터 1씩 늘어난다")
	void toRoom_sendsToRoomTopicWithIncreasingSeq_whenCalledRepeatedly() {
		broadcaster.toRoom(ROOM_ID, "PLAYER_JOINED", "a");
		broadcaster.toRoom(ROOM_ID, "PLAYER_LEFT", "b");

		List<EventEnvelope> sent = capturedRoomEvents(2);
		assertThat(sent).extracting(EventEnvelope::seq).containsExactly(1L, 2L);
		assertThat(sent).extracting(EventEnvelope::type).containsExactly("PLAYER_JOINED", "PLAYER_LEFT");
		assertThat(sent).extracting(EventEnvelope::roomId).containsOnly(ROOM_ID);
		assertThat(sent).extracting(EventEnvelope::payload).containsExactly("a", "b");
	}

	@Test
	@DisplayName("봉투의 serverTime은 주입된 Clock의 현재 시각(밀리초)이다")
	void toRoom_setsServerTimeFromClock_whenSending() {
		clock.set(START.plusSeconds(5));

		broadcaster.toRoom(ROOM_ID, "PLAYER_JOINED", "a");

		assertThat(capturedRoomEvents(1).get(0).serverTime()).isEqualTo(START.plusSeconds(5).toEpochMilli());
	}

	@Test
	@DisplayName("멀티 정상 종료 알림은 이전 순번을 이어 보내고 방 정리 직후 순번을 해제한다")
	void clearsSequenceAfterFinalMultiplayerEvent() {
		var rooms = new RoomService(roomRegistry, new RandomInviteCodeGenerator(), broadcaster, clock,
				() -> List.of(broadcaster));
		Room room = rooms.createRoom(new Principal(PrincipalType.USER, "1", "방장"), GameMode.MULTI, 2);
		room.withLock(() -> {
			rooms.markPlaying(room);
			broadcaster.toRoom(room.roomId(), "RANKING_UPDATED", "ranking");
			broadcaster.toRoom(room.roomId(), "GAME_FINISHED", "result");
			rooms.finishGame(room, () -> {});
			return null;
		});
		assertThat(broadcaster.lastSeq(room.roomId())).isZero();
		var events = ArgumentCaptor.forClass(EventEnvelope.class);
		verify(template, org.mockito.Mockito.times(2)).convertAndSend(
				eq("/topic/rooms/" + room.roomId()), (Object) events.capture());
		assertThat(events.getAllValues()).extracting(EventEnvelope::seq).containsExactly(1L, 2L);
	}

	@Test
	@DisplayName("방마다 번호를 따로 센다")
	void toRoom_countsSeparately_whenRoomsDiffer() {
		broadcaster.toRoom(ROOM_ID, "A", "x");
		broadcaster.toRoom(ROOM_ID, "B", "x");
		broadcaster.toRoom("room-2", "A", "x");

		assertThat(broadcaster.lastSeq(ROOM_ID)).isEqualTo(2);
		assertThat(broadcaster.lastSeq("room-2")).isEqualTo(1);
	}

	@Test
	@DisplayName("보낸 적 없는 방의 마지막 번호는 0이다")
	void lastSeq_returnsZero_whenNothingSent() {
		assertThat(broadcaster.lastSeq("never-used")).isZero();
	}

	@Test
	@DisplayName("개인 이벤트는 그 자리 사람의 /queue/events로 가고, 번호는 방 번호와 따로 센다")
	void toSeat_sendsToUserQueueWithOwnSeq_whenSeated() {
		broadcaster.toRoom(ROOM_ID, "PLAYER_JOINED", "a");
		broadcaster.toSeat(ROOM_ID, 0, "RUMOR_RECEIVED", "r1");
		broadcaster.toSeat(ROOM_ID, 0, "RUMOR_RECEIVED", "r2");

		ArgumentCaptor<EventEnvelope> captor = ArgumentCaptor.forClass(EventEnvelope.class);
		verify(template, org.mockito.Mockito.times(2))
				.convertAndSendToUser(eq(GatewayUser.destinationName(HOST.identityKey(), ROOM_ID)), eq("/queue/events"), captor.capture());
		assertThat(captor.getAllValues()).extracting(EventEnvelope::seq).containsExactly(1L, 2L);
		assertThat(broadcaster.lastSeq(ROOM_ID)).isEqualTo(1);
	}

	@Test
	@DisplayName("자리를 찾지 못하면 개인 이벤트를 보내지 않는다")
	void toSeat_sendsNothing_whenSeatIsMissing() {
		broadcaster.toSeat(ROOM_ID, 3, "RUMOR_RECEIVED", "r");
		broadcaster.toSeat("no-room", 0, "RUMOR_RECEIVED", "r");

		verify(template, never()).convertAndSendToUser(any(), any(), any(Object.class));
	}

	@Test
	@DisplayName("보내기가 실패하면 번호를 올리지 않아 번호가 비지 않는다")
	void toRoom_doesNotAdvanceSeq_whenSendFails() {
		doThrow(new IllegalStateException("send failed")).doNothing()
				.when(template).convertAndSend(any(String.class), any(Object.class));

		try {
			broadcaster.toRoom(ROOM_ID, "A", "x");
		} catch (IllegalStateException expected) {
			// 방 모듈의 알림 쪽이 삼킨다
		}
		broadcaster.toRoom(ROOM_ID, "B", "x");

		assertThat(broadcaster.lastSeq(ROOM_ID)).isEqualTo(1);
	}

	@Test
	@DisplayName("동시에 보내도 번호가 겹치지 않고, 보낸 순서가 번호 순서와 같다")
	void toRoom_keepsSendOrderEqualToSeqOrder_whenCalledConcurrently() throws Exception {
		int threads = 8;
		int perThread = 200;
		List<Long> sentOrder = Collections.synchronizedList(new ArrayList<>());
		org.mockito.Mockito.doAnswer(invocation -> {
			sentOrder.add(((EventEnvelope) invocation.getArgument(1)).seq());
			return null;
		}).when(template).convertAndSend(any(String.class), any(Object.class));

		ExecutorService pool = Executors.newFixedThreadPool(threads);
		CountDownLatch start = new CountDownLatch(1);
		for (int t = 0; t < threads; t++) {
			pool.submit(() -> {
				start.await();
				for (int i = 0; i < perThread; i++) {
					broadcaster.toRoom(ROOM_ID, "A", "x");
				}
				return null;
			});
		}
		start.countDown();
		pool.shutdown();
		assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();

		assertThat(sentOrder).hasSize(threads * perThread);
		for (int i = 0; i < sentOrder.size(); i++) {
			assertThat(sentOrder.get(i)).isEqualTo(i + 1L);
		}
		assertThat(broadcaster.lastSeq(ROOM_ID)).isEqualTo(threads * perThread);
	}

	@Test
	@DisplayName("방이 정리된 직후에는 번호를 남겨 두어, 마지막 알림이 1번으로 돌아가지 않는다")
	void onRoomClosed_keepsSeq_whenRetentionNotElapsed() {
		Room room = roomRegistry.findById(ROOM_ID).orElseThrow();
		broadcaster.toRoom(ROOM_ID, "A", "x");
		broadcaster.onRoomClosed(room);

		broadcaster.toRoom(ROOM_ID, "ROOM_CLOSED", "x");

		assertThat(broadcaster.lastSeq(ROOM_ID)).isEqualTo(2);
	}

	@Test
	@DisplayName("정리된 지 보관 시간이 지난 방의 번호는 다른 방이 정리될 때 지워진다")
	void onRoomClosed_purgesOldState_whenRetentionElapsed() {
		Room room = roomRegistry.findById(ROOM_ID).orElseThrow();
		Room other = Room.create("room-2", "XYZ234", GameMode.SINGLE, HOST, START, 1);
		broadcaster.toRoom(ROOM_ID, "A", "x");
		broadcaster.toRoom("room-2", "A", "x");
		broadcaster.onRoomClosed(room);

		clock.set(START.plus(StompRoomBroadcaster.CLOSED_STATE_RETENTION).plusSeconds(1));
		broadcaster.onRoomClosed(other);

		assertThat(broadcaster.lastSeq(ROOM_ID)).isZero();
		assertThat(broadcaster.lastSeq("room-2")).isEqualTo(1);
	}

	@SuppressWarnings("unchecked")
	private List<EventEnvelope> capturedRoomEvents(int expectedCount) {
		ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
		verify(template, org.mockito.Mockito.times(expectedCount))
				.convertAndSend(eq("/topic/rooms/" + ROOM_ID), captor.capture());
		return (List<EventEnvelope>) (List<?>) captor.getAllValues();
	}

	private static final class MutableClock extends Clock {
		private Instant now;

		MutableClock(Instant now) {
			this.now = now;
		}

		void set(Instant now) {
			this.now = now;
		}

		@Override
		public ZoneOffset getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(java.time.ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return now;
		}
	}
}
