package com.if1997.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import com.if1997.common.error.ApiException;
import com.if1997.common.error.ErrorCode;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;

class RoomServiceTest {

	private static final Instant NOW = Instant.parse("2026-12-11T06:00:00Z");
	private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

	private final RoomRegistry registry = new RoomRegistry();

	private RoomService serviceWith(InviteCodeGenerator generator) {
		return new RoomService(registry, generator, FIXED_CLOCK);
	}

	private static Principal guest(String id) {
		return new Principal(PrincipalType.GUEST, id, "손님" + id);
	}

	/** 미리 정한 코드를 차례로 돌려준다. */
	private static InviteCodeGenerator codesInOrder(String... codes) {
		Queue<String> queue = new ArrayDeque<>(List.of(codes));
		return queue::remove;
	}

	@Test
	void 같이_하기_방을_만들면_만든_사람이_0번_자리의_방장이고_대기실_상태다() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		Principal creator = guest("a");

		Room room = service.createRoom(creator, GameMode.MULTI);

		assertThat(room.roomId()).isNotBlank();
		assertThat(room.inviteCode()).isEqualTo("ABC234");
		assertThat(room.mode()).isEqualTo(GameMode.MULTI);
		assertThat(room.status()).isEqualTo(RoomStatus.LOBBY);
		assertThat(room.hostSeat()).isZero();
		assertThat(room.lastActivityAt()).isEqualTo(NOW);
		assertThat(room.seats()).singleElement().satisfies(seat -> {
			assertThat(seat.seat()).isZero();
			assertThat(seat.principal()).isEqualTo(creator);
			assertThat(seat.nickname()).isEqualTo(creator.nickname());
			assertThat(seat.joinedAt()).isEqualTo(NOW);
			assertThat(seat.connected()).isTrue();
		});
	}

	@Test
	void 만든_방은_roomId와_초대_코드로_찾을_수_있다() {
		Room room = serviceWith(codesInOrder("ABC234")).createRoom(guest("a"), GameMode.MULTI);

		assertThat(registry.findById(room.roomId())).containsSame(room);
		assertThat(registry.findByInviteCode("ABC234")).containsSame(room);
	}

	@Test
	void 혼자_하기_방은_초대_코드가_null이고_코드_생성기를_부르지_않는다() {
		InviteCodeGenerator mustNotBeCalled = () -> {
			throw new AssertionError("혼자 하기에서 초대 코드를 만들면 안 됩니다");
		};

		Room room = serviceWith(mustNotBeCalled).createRoom(guest("a"), GameMode.SINGLE);

		assertThat(room.inviteCode()).isNull();
		assertThat(room.hostSeat()).isZero();
		assertThat(registry.findById(room.roomId())).containsSame(room);
	}

	@Test
	void 이미_방에_있는_사람이_또_만들면_ALREADY_IN_ROOM으로_거절하고_처음_방은_그대로다() {
		RoomService service = serviceWith(codesInOrder("ABC234", "DEF567"));
		Principal creator = guest("a");
		Room first = service.createRoom(creator, GameMode.MULTI);

		assertThatThrownBy(() -> service.createRoom(creator, GameMode.SINGLE))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.ALREADY_IN_ROOM);
		assertThat(registry.findById(first.roomId())).containsSame(first);
		assertThat(registry.findByInviteCode("DEF567")).isEmpty();
	}

	@Test
	void 회원과_손님의_id가_같아도_다른_사람으로_본다() {
		RoomService service = serviceWith(codesInOrder("ABC234", "DEF567"));

		service.createRoom(new Principal(PrincipalType.USER, "1", "회원"), GameMode.MULTI);
		Room guestRoom = service.createRoom(new Principal(PrincipalType.GUEST, "1", "손님"), GameMode.MULTI);

		assertThat(guestRoom.inviteCode()).isEqualTo("DEF567");
	}

	@Test
	void 초대_코드가_다른_방과_겹치면_다시_뽑는다() {
		RoomService service = serviceWith(codesInOrder("ABC234", "ABC234", "XYZ789"));
		Room first = service.createRoom(guest("a"), GameMode.MULTI);

		Room second = service.createRoom(guest("b"), GameMode.MULTI);

		assertThat(second.inviteCode()).isEqualTo("XYZ789");
		assertThat(registry.findByInviteCode("ABC234")).containsSame(first);
	}

	@Test
	void 초대_코드가_계속_겹쳐_실패하면_그_사람의_방_배정을_풀어_다시_만들_수_있다() {
		RoomService service = serviceWith(() -> "ABC234");
		service.createRoom(guest("a"), GameMode.MULTI);
		Principal unlucky = guest("b");

		assertThatThrownBy(() -> service.createRoom(unlucky, GameMode.MULTI))
				.isInstanceOf(IllegalStateException.class);

		Room retried = service.createRoom(unlucky, GameMode.SINGLE);
		assertThat(retried.seats().get(0).principal()).isEqualTo(unlucky);
	}

	@Test
	void 같은_사람이_동시에_여러_번_만들어도_방은_하나만_생긴다() throws Exception {
		RoomService service = serviceWith(new RandomInviteCodeGenerator());
		Principal creator = guest("a");

		List<Object> results = runConcurrently(20, () -> service.createRoom(creator, GameMode.MULTI));

		long created = results.stream().filter(Room.class::isInstance).count();
		long rejected = results.stream()
				.filter(r -> r instanceof ApiException e && e.errorCode() == ErrorCode.ALREADY_IN_ROOM)
				.count();
		assertThat(created).isEqualTo(1);
		assertThat(rejected).isEqualTo(19);
	}

	@Test
	void 여러_사람이_동시에_만들면_모두_서로_다른_방과_초대_코드를_받는다() throws Exception {
		RoomService service = serviceWith(new RandomInviteCodeGenerator());
		int people = 50;
		List<Callable<Object>> tasks = new ArrayList<>();
		for (int i = 0; i < people; i++) {
			Principal creator = guest("p" + i);
			tasks.add(() -> service.createRoom(creator, GameMode.MULTI));
		}

		List<Object> results = runConcurrently(tasks);

		Set<String> roomIds = new HashSet<>();
		Set<String> inviteCodes = new HashSet<>();
		for (Object result : results) {
			assertThat(result).isInstanceOf(Room.class);
			Room room = (Room) result;
			roomIds.add(room.roomId());
			inviteCodes.add(room.inviteCode());
			assertThat(registry.findByInviteCode(room.inviteCode())).containsSame(room);
		}
		assertThat(roomIds).hasSize(people);
		assertThat(inviteCodes).hasSize(people);
	}

	private static List<Object> runConcurrently(int times, Callable<Object> task) throws Exception {
		List<Callable<Object>> tasks = new ArrayList<>();
		for (int i = 0; i < times; i++) {
			tasks.add(task);
		}
		return runConcurrently(tasks);
	}

	/** 모든 작업을 한꺼번에 출발시키고, 결과나 던진 예외를 모아 돌려준다. */
	private static List<Object> runConcurrently(List<Callable<Object>> tasks) throws Exception {
		ExecutorService executor = Executors.newFixedThreadPool(tasks.size());
		CountDownLatch start = new CountDownLatch(1);
		try {
			List<Future<Object>> futures = new ArrayList<>();
			for (Callable<Object> task : tasks) {
				futures.add(executor.submit(() -> {
					start.await();
					return task.call();
				}));
			}
			start.countDown();

			List<Object> results = new ArrayList<>();
			for (Future<Object> future : futures) {
				try {
					results.add(future.get(10, TimeUnit.SECONDS));
				} catch (ExecutionException e) {
					results.add(e.getCause());
				}
			}
			return results;
		} finally {
			executor.shutdownNow();
		}
	}
}
