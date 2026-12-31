package com.if1997.domain.room.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.event.RoomBroadcaster;
import com.if1997.contract.fake.RecordingRoomBroadcaster;
import com.if1997.contract.fake.RecordingRoomBroadcaster.Sent;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.contract.room.RoomContext;
import com.if1997.domain.room.dto.event.RoomClosedPayload;
import com.if1997.domain.room.invite.InviteCodeGenerator;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

/** 방 정리 (F3-4): 모두 나가면 방이 사라지고, 혼자 하기는 24시간 동안 입력이 없거나 플레이어가 포기하면 정리된다. */
class RoomCleanupTest {

	private static final Instant NOW = Instant.parse("2026-12-11T06:00:00Z");
	private static final Duration ONE_SECOND = Duration.ofSeconds(1);

	private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
	private final RoomRegistry registry = new RoomRegistry(meters);
	private final MutableClock clock = new MutableClock(NOW);
	private final RecordingRoomBroadcaster broadcaster = new RecordingRoomBroadcaster();
	private final RoomService service = new RoomService(
			registry, codesInOrder("ABC234", "DEF567", "GHJ892"), broadcaster, clock);

	private static Principal member(String id) {
		return new Principal(PrincipalType.USER, id, "회원" + id);
	}

	private static Principal guest(String id) {
		return new Principal(PrincipalType.GUEST, id, "손님" + id);
	}

	private static InviteCodeGenerator codesInOrder(String... codes) {
		Queue<String> queue = new ArrayDeque<>(List.of(codes));
		return queue::remove;
	}

	private static ErrorCode errorCodeOf(Throwable e) {
		return ((ApiException) e).errorCode();
	}

	private static void markPlaying(Room room) {
		room.withLock(() -> {
			room.markPlaying();
			return null;
		});
	}

	/** 테스트에서 시간을 직접 넘기는 시계. */
	private static final class MutableClock extends Clock {

		private Instant now;

		MutableClock(Instant now) {
			this.now = now;
		}

		synchronized void advance(Duration duration) {
			now = now.plus(duration);
		}

		@Override
		public synchronized Instant instant() {
			return now;
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			throw new UnsupportedOperationException();
		}
	}

	// ---- 모두 나가면 방이 사라짐 ----

	@Test
	void 마지막_사람이_나가면_방과_초대_코드를_더_찾을_수_없다() {
		Principal host = member("host");
		Principal player = guest("b");
		Room room = service.createRoom(host, GameMode.MULTI, 4);
		service.joinByInviteCode(player, "ABC234");

		service.leave(host, room.roomId());
		service.leave(player, room.roomId());

		assertThat(room.isClosed()).isTrue();
		assertThat(registry.findById(room.roomId())).isEmpty();
		assertThat(registry.findByInviteCode("ABC234")).isEmpty();
		assertThatThrownBy(() -> service.preview("ABC234"))
				.extracting(RoomCleanupTest::errorCodeOf).isEqualTo(ErrorCode.ROOM_NOT_FOUND);
		assertThatThrownBy(() -> service.joinByInviteCode(guest("c"), "ABC234"))
				.extracting(RoomCleanupTest::errorCodeOf).isEqualTo(ErrorCode.ROOM_NOT_FOUND);
		assertThatThrownBy(() -> service.leave(player, room.roomId()))
				.extracting(RoomCleanupTest::errorCodeOf).isEqualTo(ErrorCode.ROOM_NOT_FOUND);
	}

	@Test
	void 한_명이라도_남아_있으면_방은_그대로다() {
		Principal host = member("host");
		Room room = service.createRoom(host, GameMode.MULTI, 4);
		service.joinByInviteCode(guest("b"), "ABC234");

		service.leave(host, room.roomId());

		assertThat(room.isClosed()).isFalse();
		assertThat(registry.findById(room.roomId())).containsSame(room);
		assertThat(registry.findByInviteCode("ABC234")).containsSame(room);
	}

	@Test
	void 혼자_하기에서_나가면_방이_사라진다() {
		Principal player = guest("a");
		Room room = service.createRoom(player, GameMode.SINGLE);

		service.leave(player, room.roomId());

		assertThat(registry.findById(room.roomId())).isEmpty();
		assertThat(registry.findAll()).isEmpty();
	}

	@Test
	void 사라진_방에서_나간_사람은_새_방을_만들_수_있다() {
		Principal host = member("host");
		Room room = service.createRoom(host, GameMode.MULTI, 4);
		service.leave(host, room.roomId());

		Room next = service.createRoom(host, GameMode.MULTI, 4);

		assertThat(registry.findById(next.roomId())).containsSame(next);
		assertThat(registry.findAll()).containsExactly(next);
	}

	@Test
	void 마지막_퇴장과_입장이_동시에_와도_지워진_방에_자리가_생기지_않는다() throws Exception {
		for (int round = 0; round < 100; round++) {
			RoomRegistry roundRegistry = new RoomRegistry();
			RoomService roundService = new RoomService(
					roundRegistry, codesInOrder("ABC234"), new RecordingRoomBroadcaster(), clock);
			Principal host = member("host");
			Principal joiner = guest("b");
			Room room = roundService.createRoom(host, GameMode.MULTI, 4);

			Object[] results = runBoth(
					() -> {
						roundService.leave(host, room.roomId());
						return "left";
					},
					() -> roundService.joinByInviteCode(joiner, "ABC234"));

			if (results[1] instanceof JoinResult) {
				// 입장이 먼저: 방은 남고 들어온 사람이 앉아 있다.
				assertThat(roundRegistry.findById(room.roomId())).containsSame(room);
				assertThat(room.seats()).extracting(seat -> seat.principal()).containsExactly(joiner);
			} else {
				// 퇴장이 먼저: 방은 사라졌고 입장은 ROOM_NOT_FOUND, 들어오려던 사람은 어느 방에도 묶이지 않는다.
				assertThat(errorCodeOf((Throwable) results[1])).isEqualTo(ErrorCode.ROOM_NOT_FOUND);
				assertThat(roundRegistry.findById(room.roomId())).isEmpty();
				assertThat(room.seats()).isEmpty();
				assertThat(roundService.createRoom(joiner, GameMode.SINGLE)).isNotNull();
			}
		}
	}

	// ---- 혼자 하기 방치 정리 ----

	@Test
	void 혼자_하기는_마지막_입력_뒤_24시간이_되기_직전까지는_남는다() {
		Room room = service.createRoom(guest("a"), GameMode.SINGLE);
		clock.advance(RoomService.SINGLE_IDLE_TIMEOUT.minus(ONE_SECOND));

		int closed = service.closeExpiredRooms();

		assertThat(closed).isZero();
		assertThat(registry.findById(room.roomId())).containsSame(room);
	}

	@Test
	void 혼자_하기는_마지막_입력_뒤_24시간이_되면_정리되고_그_사람은_새_방을_만들_수_있다() {
		Principal player = guest("a");
		Room room = service.createRoom(player, GameMode.SINGLE);
		clock.advance(RoomService.SINGLE_IDLE_TIMEOUT);

		int closed = service.closeExpiredRooms();

		assertThat(closed).isEqualTo(1);
		assertThat(room.isClosed()).isTrue();
		assertThat(registry.findById(room.roomId())).isEmpty();
		assertThat(service.createRoom(player, GameMode.SINGLE)).isNotNull();
	}

	@Test
	void 게임_중인_혼자_하기도_24시간_동안_입력이_없으면_정리된다() {
		Principal player = guest("a");
		Room room = service.createRoom(player, GameMode.SINGLE);
		markPlaying(room);
		clock.advance(RoomService.SINGLE_IDLE_TIMEOUT);

		service.closeExpiredRooms();

		assertThat(registry.findById(room.roomId())).isEmpty();
		assertThat(service.createRoom(player, GameMode.SINGLE)).isNotNull();
	}

	@Test
	void RoomContext로_입력을_남기면_24시간을_그때부터_다시_센다() {
		Room room = service.createRoom(guest("a"), GameMode.SINGLE);
		clock.advance(Duration.ofHours(16));
		RoomContext context = room;
		context.withLock(() -> {
			context.recordActivity(clock.instant());
			return null;
		});
		clock.advance(Duration.ofHours(16));

		service.closeExpiredRooms();

		assertThat(room.lastActivityAt()).isEqualTo(NOW.plus(Duration.ofHours(16)));
		assertThat(registry.findById(room.roomId())).containsSame(room);

		clock.advance(Duration.ofHours(8));
		service.closeExpiredRooms();

		assertThat(registry.findById(room.roomId())).isEmpty();
	}

	@Test
	void 같이_하기_방은_24시간이_지나도_정리하지_않는다() {
		Room lobby = service.createRoom(member("a"), GameMode.MULTI, 4);
		Room playing = service.createRoom(member("b"), GameMode.MULTI, 4);
		service.joinByInviteCode(guest("c"), playing.inviteCode());
		markPlaying(playing);
		clock.advance(RoomService.SINGLE_IDLE_TIMEOUT.multipliedBy(3));

		int closed = service.closeExpiredRooms();

		assertThat(closed).isZero();
		assertThat(registry.findAll()).containsExactlyInAnyOrder(lobby, playing);
	}

	@Test
	void 오래된_혼자_하기_방만_골라서_정리한다() {
		Room old = service.createRoom(guest("a"), GameMode.SINGLE);
		clock.advance(Duration.ofHours(12));
		Room fresh = service.createRoom(guest("b"), GameMode.SINGLE);
		Room multi = service.createRoom(member("c"), GameMode.MULTI, 4);
		clock.advance(Duration.ofHours(12));

		int closed = service.closeExpiredRooms();

		assertThat(closed).isEqualTo(1);
		assertThat(registry.findAll()).containsExactlyInAnyOrder(fresh, multi);
		assertThat(old.isClosed()).isTrue();
	}

	@Test
	void 방치로_정리하면_방_전체에_ROOM_CLOSED_IDLE을_보낸다() {
		Room room = service.createRoom(guest("a"), GameMode.SINGLE);
		clock.advance(RoomService.SINGLE_IDLE_TIMEOUT);
		broadcaster.clear();

		service.closeExpiredRooms();

		assertThat(broadcaster.sent()).containsExactly(
				new Sent(room.roomId(), null, RoomEvents.ROOM_CLOSED, new RoomClosedPayload(RoomClosedPayload.Reason.IDLE)));
	}

	@Test
	void 정리하지_않은_방에는_ROOM_CLOSED를_보내지_않는다() {
		service.createRoom(guest("a"), GameMode.SINGLE);
		clock.advance(RoomService.SINGLE_IDLE_TIMEOUT.minus(ONE_SECOND));
		broadcaster.clear();

		service.closeExpiredRooms();

		assertThat(broadcaster.sent()).isEmpty();
	}

	@Test
	void 마지막_사람이_나가서_사라질_때는_받을_사람이_없으므로_ROOM_CLOSED를_보내지_않는다() {
		Principal host = member("host");
		Room room = service.createRoom(host, GameMode.MULTI, 4);
		broadcaster.clear();

		service.leave(host, room.roomId());

		assertThat(broadcaster.sent()).extracting(Sent::type).containsExactly(RoomEvents.PLAYER_LEFT);
	}

	@Test
	void ROOM_CLOSED_전송이_실패해도_방은_정리되고_다른_방도_계속_정리한다() {
		RoomBroadcaster failing = new RoomBroadcaster() {
			@Override
			public void toRoom(String roomId, String type, Object payload) {
				throw new IllegalStateException("전송 실패");
			}

			@Override
			public void toSeat(String roomId, int seat, String type, Object payload) {
				throw new IllegalStateException("전송 실패");
			}
		};
		RoomService failingService = new RoomService(registry, codesInOrder(), failing, clock);
		Room first = failingService.createRoom(guest("a"), GameMode.SINGLE);
		Room second = failingService.createRoom(guest("b"), GameMode.SINGLE);
		clock.advance(RoomService.SINGLE_IDLE_TIMEOUT);

		int closed = failingService.closeExpiredRooms();

		assertThat(closed).isEqualTo(2);
		assertThat(first.isClosed()).isTrue();
		assertThat(second.isClosed()).isTrue();
		assertThat(registry.findAll()).isEmpty();
	}

	@Test
	void 스케줄러는_RoomService의_정리를_부른다() {
		Room room = service.createRoom(guest("a"), GameMode.SINGLE);
		clock.advance(RoomService.SINGLE_IDLE_TIMEOUT);

		new RoomCleaner(service).closeExpiredRooms();

		assertThat(registry.findById(room.roomId())).isEmpty();
	}

	private static Object[] runBoth(Callable<Object> first,
			Callable<Object> second) throws Exception {
		ExecutorService executor = Executors.newFixedThreadPool(2);
		CountDownLatch start = new CountDownLatch(1);
		try {
			List<Future<Object>> futures = new ArrayList<>();
			for (Callable<Object> task : List.of(first, second)) {
				futures.add(executor.submit(() -> {
					start.await();
					return task.call();
				}));
			}
			start.countDown();
			Object[] results = new Object[2];
			for (int i = 0; i < 2; i++) {
				try {
					results[i] = futures.get(i).get(10, TimeUnit.SECONDS);
				} catch (ExecutionException e) {
					results[i] = e.getCause();
				}
			}
			return results;
		} finally {
			executor.shutdownNow();
		}
	}

	// ---- 방 정리 알림 (RoomCloseListener) ----

	@Test
	void 방을_정리하면_RoomCloseListener를_방_락_안에서_한_번씩_부른다() {
		List<String> closed = new ArrayList<>();
		RoomService notifying = new RoomService(registry, codesInOrder("ABC234"), broadcaster, clock,
				() -> List.of(room -> {
					room.recordActivity(clock.instant()); // 락 밖이면 예외가 나서 아래 기록이 남지 않는다
					closed.add(room.roomId() + ":" + ((Room) room).isClosed() + ":" + registry.findById(room.roomId()).isEmpty());
				}));
		Room lobby = notifying.createRoom(member("a"), GameMode.MULTI, 4);
		Room idle = notifying.createRoom(guest("b"), GameMode.SINGLE);

		notifying.leave(member("a"), lobby.roomId());
		clock.advance(RoomService.SINGLE_IDLE_TIMEOUT);
		notifying.closeExpiredRooms();

		assertThat(closed).containsExactly(lobby.roomId() + ":true:true", idle.roomId() + ":true:true");
	}

	@Test
	void RoomCloseListener가_실패해도_방은_정리되고_ROOM_CLOSED를_보낸다() {
		RoomService notifying = new RoomService(registry, codesInOrder(), broadcaster, clock,
				() -> List.of(room -> {
					throw new IllegalStateException("받는 쪽 실패");
				}));
		Room room = notifying.createRoom(guest("a"), GameMode.SINGLE);
		clock.advance(RoomService.SINGLE_IDLE_TIMEOUT);

		assertThat(notifying.closeExpiredRooms()).isEqualTo(1);

		assertThat(room.isClosed()).isTrue();
		assertThat(registry.findById(room.roomId())).isEmpty();
		assertThat(broadcaster.sent()).extracting(Sent::type).containsExactly(RoomEvents.ROOM_CLOSED);
	}

	// ---- 혼자 하기 포기 ----

	@Test
	@DisplayName("멀티 종료 즉시 초대 코드와 좌석을 해제하고 새 방에 입장할 수 있다")
	void releasesInviteAndSeatsImmediatelyAfterMultiplayer() {
		var host = member("host");
		var player = guest("player");
		var room = service.createRoom(host, GameMode.MULTI, 4);
		String code = room.inviteCode();
		var joined = service.joinByInviteCode(player, code);
		markPlaying(room);
		assertThat(service.joinByInviteCode(player, code)).isEqualTo(joined);
		assertThat(registry.canSubscribe(room.roomId(), player)).isTrue();

		finish(room);

		assertThat(registry.findByInviteCode(code)).isEmpty();
		assertThatThrownBy(() -> service.preview(code))
				.extracting(RoomCleanupTest::errorCodeOf).isEqualTo(ErrorCode.ROOM_NOT_FOUND);
		for (var principal : List.of(host, player, guest("other"))) {
			assertThatThrownBy(() -> service.joinByInviteCode(principal, code))
					.extracting(RoomCleanupTest::errorCodeOf).isEqualTo(ErrorCode.ROOM_NOT_FOUND);
			assertThat(registry.canSubscribe(room.roomId(), principal)).isFalse();
		}
		assertThat(registry.findById(room.roomId())).isEmpty();
		assertThat(room.isClosed()).isTrue();
		assertThatThrownBy(() -> service.withMemberLock(player, room.roomId(), seat -> seat))
				.extracting(RoomCleanupTest::errorCodeOf).isEqualTo(ErrorCode.ROOM_NOT_FOUND);
		var next = service.createRoom(host, GameMode.MULTI, 4);
		assertThat(service.joinByInviteCode(player, next.inviteCode()).roomId()).isEqualTo(next.roomId());
	}

	@Test
	@DisplayName("멀티 종료 알림 중 생성한 새 방과 좌석을 이전 방 정리 후에도 유지한다")
	void preservesNewRoomCreatedDuringSettlement() {
		var host = member("host");
		var player = guest("player");
		Room room = service.createRoom(host, GameMode.MULTI, 2);
		service.joinByInviteCode(player, room.inviteCode());
		markPlaying(room);
		room.withLock(() -> {
			service.finishGame(room, () -> {
				var next = service.createRoom(host, GameMode.MULTI, 2);
				service.joinByInviteCode(player, next.inviteCode());
			});
			return null;
		});

		assertThat(registry.findById(room.roomId())).isEmpty();
		var nextId = registry.roomIdOfMember(host.identityKey(), GameMode.MULTI).orElseThrow();
		assertThat(nextId).isNotEqualTo(room.roomId());
		assertThat(registry.findById(nextId)).isPresent();
		assertThat(registry.roomIdOfMember(player.identityKey(), GameMode.MULTI)).contains(nextId);
	}

	@Test
	@DisplayName("종료된 싱글 방은 24시간 뒤 한 번만 정리하고 같은 회원의 새 방은 유지한다")
	void expiresFinishedSingleWithoutReleasingNewAssignment() {
		var host = member("host");
		Room room = service.createRoom(host, GameMode.SINGLE);
		markPlaying(room);
		clock.advance(Duration.ofHours(1));
		room.withLock(() -> {
			service.finishGame(room, () -> {});
			return null;
		});
		clock.advance(Duration.ofHours(24).minus(ONE_SECOND));
		Room next = service.createRoom(host, GameMode.SINGLE);
		assertThat(service.closeExpiredRooms()).isZero();
		assertThat(registry.findById(room.roomId())).contains(room);
		clock.advance(ONE_SECOND);
		assertThat(service.closeExpiredRooms()).isOne();
		assertThat(service.closeExpiredRooms()).isZero();
		assertThat(registry.findById(room.roomId())).isEmpty();
		assertThat(registry.roomIdOfMember(host.identityKey(), GameMode.SINGLE)).contains(next.roomId());
	}

	@Test
	@DisplayName("초대 코드 조회와 방 잠금 사이에 끝난 방은 입장을 거부한다")
	void finishBetweenInviteLookupAndLockRejectsStaleRoom() {
		// 조회가 끝난 직후 다른 요청이 방 락을 먼저 획득해 게임을 끝낸 경우를 재현한다.
		for (boolean preview : List.of(true, false)) {
			var registry = new RoomRegistry() {
				@Override
				public Optional<Room> findByInviteCode(String code) {
					Room found = super.findByInviteCode(code).orElseThrow();
					found.withLock(() -> {
						found.markFinished(clock.instant());
						return null;
					});
					return Optional.of(found);
				}
			};
			var rooms = new RoomService(registry, codesInOrder("ABC234"), broadcaster, clock);
			var host = member("host");
			var room = rooms.createRoom(host, GameMode.MULTI, 4);
			markPlaying(room);
			assertThatThrownBy(() -> {
				if (preview) rooms.preview(room.inviteCode());
				else rooms.joinByInviteCode(host, room.inviteCode());
			}).extracting(RoomCleanupTest::errorCodeOf).isEqualTo(ErrorCode.ROOM_NOT_FOUND);
		}
	}

	@Test
	void activeRoomsExcludeFinishedAndAbandonedGames() {
		var gauge = meters.get("game.rooms.active").gauge();
		var first = service.createRoom(guest("first"), GameMode.SINGLE);
		var second = service.createRoom(guest("second"), GameMode.SINGLE);
		markPlaying(first);
		assertThat(gauge.value()).isEqualTo(2);
		finish(first);
		assertThat(gauge.value()).isEqualTo(1);
		service.abandon(guest("second"), second.roomId());
		assertThat(gauge.value()).isZero();
		assertThat(registry.findById(first.roomId())).containsSame(first);
	}

	private void finish(Room room) {
		room.withLock(() -> {
			service.finishGame(room, () -> {});
			return null;
		});
	}

	@Test
	void 게임_중인_혼자_하기는_나가도_새_방을_만들_수_없지만_포기하면_방이_사라지고_바로_만들_수_있다() {
		Principal player = guest("a");
		Room room = service.createRoom(player, GameMode.SINGLE);
		markPlaying(room);
		service.leave(player, room.roomId());
		assertThatThrownBy(() -> service.createRoom(player, GameMode.SINGLE))
				.satisfies(e -> assertThat(errorCodeOf(e)).isEqualTo(ErrorCode.ALREADY_IN_ROOM));

		service.abandon(player, room.roomId());

		assertThat(room.isClosed()).isTrue();
		assertThat(registry.findById(room.roomId())).isEmpty();
		assertThat(registry.roomIdOfMember(player.identityKey())).isEmpty();
		assertThat(service.createRoom(player, GameMode.SINGLE)).isNotNull();
	}

	@Test
	void 대기실인_혼자_하기도_포기하면_정리된다() {
		Principal player = guest("a");
		Room room = service.createRoom(player, GameMode.SINGLE);

		service.abandon(player, room.roomId());

		assertThat(registry.findById(room.roomId())).isEmpty();
		assertThat(service.createRoom(player, GameMode.SINGLE)).isNotNull();
	}

	@Test
	void 포기하면_방_전체에_ROOM_CLOSED_ABANDONED를_한_번_보낸다() {
		Room room = service.createRoom(guest("a"), GameMode.SINGLE);
		markPlaying(room);

		service.abandon(guest("a"), room.roomId());

		assertThat(broadcaster.sent()).containsExactly(new Sent(room.roomId(), null, RoomEvents.ROOM_CLOSED,
				new RoomClosedPayload(RoomClosedPayload.Reason.ABANDONED)));
	}

	@Test
	void 같은_방을_두_번_포기하면_두_번째는_ROOM_NOT_FOUND이고_알림은_다시_보내지_않는다() {
		Room room = service.createRoom(guest("a"), GameMode.SINGLE);
		service.abandon(guest("a"), room.roomId());

		assertThatThrownBy(() -> service.abandon(guest("a"), room.roomId()))
				.satisfies(e -> assertThat(errorCodeOf(e)).isEqualTo(ErrorCode.ROOM_NOT_FOUND));
		assertThat(broadcaster.sent()).hasSize(1);
	}

	@Test
	void 같이_하기_방은_포기할_수_없고_방과_자리는_그대로다() {
		Room lobby = service.createRoom(member("a"), GameMode.MULTI, 4);
		Room playing = service.createRoom(member("b"), GameMode.MULTI, 4);
		service.joinByInviteCode(guest("c"), playing.inviteCode());
		markPlaying(playing);
		broadcaster.clear();

		for (Room room : List.of(lobby, playing)) {
			Principal host = room.seats().get(0).principal();
			assertThatThrownBy(() -> service.abandon(host, room.roomId()))
					.satisfies(e -> assertThat(errorCodeOf(e)).isEqualTo(ErrorCode.INVALID_REQUEST));
		}

		assertThat(registry.findAll()).containsExactlyInAnyOrder(lobby, playing);
		assertThat(lobby.seats()).hasSize(1);
		assertThat(playing.seats()).hasSize(2);
		assertThat(registry.roomIdOfMember(member("b").identityKey())).contains(playing.roomId());
		assertThat(broadcaster.sent()).isEmpty();
	}

	@Test
	void 참가자가_아닌_사람은_남의_혼자_하기_방을_포기시킬_수_없다() {
		Room room = service.createRoom(guest("a"), GameMode.SINGLE);
		markPlaying(room);

		assertThatThrownBy(() -> service.abandon(guest("stranger"), room.roomId()))
				.satisfies(e -> assertThat(errorCodeOf(e)).isEqualTo(ErrorCode.NOT_IN_ROOM));

		assertThat(room.isClosed()).isFalse();
		assertThat(registry.findById(room.roomId())).containsSame(room);
		assertThat(broadcaster.sent()).isEmpty();
	}

	@Test
	void 없는_방을_포기하면_ROOM_NOT_FOUND() {
		assertThatThrownBy(() -> service.abandon(guest("a"), "no-such-room"))
				.satisfies(e -> assertThat(errorCodeOf(e)).isEqualTo(ErrorCode.ROOM_NOT_FOUND));
	}

	@Test
	void 끝난_방을_포기하면_아무것도_바꾸지_않는다() {
		Principal player = guest("a");
		Room room = service.createRoom(player, GameMode.SINGLE);
		markPlaying(room);
		finish(room);

		service.abandon(player, room.roomId());

		assertThat(room.isClosed()).isFalse();
		assertThat(registry.findById(room.roomId())).containsSame(room);
		assertThat(broadcaster.sent()).isEmpty();
	}

	@Test
	void 포기하면_RoomCloseListener를_방_락_안에서_한_번_부른다() {
		List<String> closed = new ArrayList<>();
		RoomService notifying = new RoomService(registry, codesInOrder(), broadcaster, clock,
				() -> List.of(room -> {
					room.recordActivity(clock.instant()); // 락 밖이면 예외가 나서 아래 기록이 남지 않는다
					closed.add(room.roomId() + ":" + ((Room) room).isClosed() + ":" + registry.findById(room.roomId()).isEmpty());
				}));
		Room room = notifying.createRoom(guest("a"), GameMode.SINGLE);
		markPlaying(room);

		notifying.abandon(guest("a"), room.roomId());

		assertThat(closed).containsExactly(room.roomId() + ":true:true");
	}

	@Test
	void 함께_하기_참가와_퇴장은_혼자_하기_만료를_연장하지_않는다() {
		var user = guest("both");
		var single = service.createRoom(user, GameMode.SINGLE);
		markPlaying(single);
		clock.advance(Duration.ofHours(23));
		var multi = service.createRoom(member("host"), GameMode.MULTI, 4);
		service.joinByInviteCode(user, multi.inviteCode());
		service.leave(user, multi.roomId());
		assertThat(registry.roomIdOfMember(user.identityKey(), GameMode.SINGLE)).contains(single.roomId());
		var joined = service.joinByInviteCode(user, multi.inviteCode());
		clock.advance(Duration.ofHours(1));
		assertThat(service.closeExpiredRooms()).isOne();
		assertThat(registry.roomIdOfMember(user.identityKey(), GameMode.SINGLE)).isEmpty();
		assertThat(registry.roomIdOfMember(user.identityKey(), GameMode.MULTI)).contains(multi.roomId());
		assertThat(service.joinByInviteCode(user, multi.inviteCode())).isEqualTo(joined);
	}

	@Test
	void 포기한_방의_뒤늦은_해제는_새_배정과_다른_모드를_보존한다() {
		var user = member("dual");
		var single = service.createRoom(user, GameMode.SINGLE);
		var multi = service.createRoom(user, GameMode.MULTI, 4);
		service.abandon(user, single.roomId());
		var next = service.createRoom(user, GameMode.SINGLE);
		registry.releaseMember(user.identityKey(), GameMode.SINGLE, single.roomId());
		assertThat(registry.roomIdOfMember(user.identityKey(), GameMode.MULTI)).contains(multi.roomId());
		service.leave(user, multi.roomId());
		assertThat(registry.roomIdOfMember(user.identityKey(), GameMode.SINGLE)).contains(next.roomId());
	}
}
