package com.if1997.domain.room.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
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

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.if1997.contract.event.RoomBroadcaster;
import com.if1997.contract.fake.RecordingRoomBroadcaster;
import com.if1997.contract.fake.RecordingRoomBroadcaster.Sent;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.contract.model.Seat;
import com.if1997.domain.room.dto.event.HostChangedPayload;
import com.if1997.domain.room.dto.event.PlayerEventPayload;
import com.if1997.domain.room.dto.response.RoomPreviewResponse;
import com.if1997.domain.room.dto.response.RoomSnapshot;
import com.if1997.domain.room.invite.InviteCodeGenerator;
import com.if1997.domain.room.invite.RandomInviteCodeGenerator;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

class RoomServiceTest {

	private static final Instant NOW = Instant.parse("2026-12-11T06:00:00Z");
	private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

	private final RoomRegistry registry = new RoomRegistry();
	private final RecordingRoomBroadcaster broadcaster = new RecordingRoomBroadcaster();

	private RoomService serviceWith(InviteCodeGenerator generator) {
		return new RoomService(registry, generator, broadcaster, FIXED_CLOCK);
	}

	private static Principal member(String id) {
		return new Principal(PrincipalType.USER, id, "회원" + id);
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
		Principal creator = member("a");

		Room room = service.createRoom(creator, GameMode.MULTI, 4);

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
			assertThat(seat.connected()).isFalse();
		});
	}

	@Test
	void 만든_방은_roomId와_초대_코드로_찾을_수_있다() {
		Room room = serviceWith(codesInOrder("ABC234")).createRoom(member("a"), GameMode.MULTI, 4);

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
		Principal creator = member("a");
		Room first = service.createRoom(creator, GameMode.MULTI, 4);

		assertThatThrownBy(() -> service.createRoom(creator, GameMode.MULTI, 4))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.ALREADY_IN_ROOM);
		assertThat(registry.findById(first.roomId())).containsSame(first);
		assertThat(registry.findByInviteCode("DEF567")).isEmpty();
	}

	@Test
	void 회원과_손님의_id가_같아도_다른_사람으로_본다() {
		RoomService service = serviceWith(codesInOrder("ABC234"));

		Room multi = service.createRoom(member("1"), GameMode.MULTI, 4);
		Room solo = service.createRoom(guest("1"), GameMode.SINGLE);

		assertThat(registry.roomIdOfMember(member("1").identityKey())).contains(multi.roomId());
		assertThat(registry.roomIdOfMember(guest("1").identityKey())).contains(solo.roomId());
	}

	@Test
	@DisplayName("서비스를 직접 호출해도 손님은 방 배정 전에 멀티 생성이 거절되고 기존 판은 유지된다")
	void rejectGuestBeforeAssigningMultiRoom() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		Principal player = guest("1");

		assertThatThrownBy(() -> service.createRoom(player, GameMode.MULTI, 4))
				.satisfies(e -> assertThat(errorCodeOf(e)).isEqualTo(ErrorCode.LOGIN_REQUIRED));
		assertThat(registry.roomIdOfMember(player.identityKey())).isEmpty();
		Room solo = service.createRoom(player, GameMode.SINGLE);
		assertThatThrownBy(() -> service.createRoom(player, GameMode.MULTI, 4))
				.satisfies(e -> assertThat(errorCodeOf(e)).isEqualTo(ErrorCode.LOGIN_REQUIRED));
		assertThat(registry.roomIdOfMember(player.identityKey())).contains(solo.roomId());
		assertThat(service.createRoom(member("2"), GameMode.MULTI, 4).inviteCode()).isEqualTo("ABC234");
	}

	@Test
	void 초대_코드가_다른_방과_겹치면_다시_뽑는다() {
		RoomService service = serviceWith(codesInOrder("ABC234", "ABC234", "XYZ789"));
		Room first = service.createRoom(member("a"), GameMode.MULTI, 4);

		Room second = service.createRoom(member("b"), GameMode.MULTI, 4);

		assertThat(second.inviteCode()).isEqualTo("XYZ789");
		assertThat(registry.findByInviteCode("ABC234")).containsSame(first);
	}

	@Test
	void 초대_코드가_계속_겹쳐_실패하면_그_사람의_방_배정을_풀어_다시_만들_수_있다() {
		RoomService service = serviceWith(() -> "ABC234");
		service.createRoom(member("a"), GameMode.MULTI, 4);
		Principal unlucky = member("b");

		assertThatThrownBy(() -> service.createRoom(unlucky, GameMode.MULTI, 4))
				.isInstanceOf(IllegalStateException.class);

		Room retried = service.createRoom(unlucky, GameMode.SINGLE);
		assertThat(retried.seats().get(0).principal()).isEqualTo(unlucky);
	}

	@Test
	void 같은_사람이_동시에_여러_번_만들어도_방은_하나만_생긴다() throws Exception {
		RoomService service = serviceWith(new RandomInviteCodeGenerator());
		Principal creator = member("a");

		List<Object> results = runConcurrently(20, () -> service.createRoom(creator, GameMode.MULTI, 4));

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
			Principal creator = member("p" + i);
			tasks.add(() -> service.createRoom(creator, GameMode.MULTI, 4));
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

	// ---- 입장 (F3-2) ----

	private static ErrorCode errorCodeOf(Object result) {
		assertThat(result).isInstanceOf(ApiException.class);
		return ((ApiException) result).errorCode();
	}

	private List<Sent> sentOfType(String type) {
		return broadcaster.sent().stream().filter(sent -> sent.type().equals(type)).toList();
	}

	@Test
	void 초대_코드로_들어오면_1번_자리를_받고_방_전체에_PLAYER_JOINED를_보낸다() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		Room room = service.createRoom(member("host"), GameMode.MULTI, 4);
		Principal joiner = guest("b");

		JoinResult result = service.joinByInviteCode(joiner, "ABC234");

		assertThat(result).isEqualTo(new JoinResult(room.roomId(), 1));
		assertThat(room.seats()).extracting(Seat::seat).containsExactly(0, 1);
		assertThat(broadcaster.sent()).containsExactly(
				new Sent(room.roomId(), null, RoomEvents.PLAYER_JOINED, new PlayerEventPayload(1, joiner.nickname())));
	}

	@Test
	void 방장을_포함해_4명까지만_들어가고_다섯_번째는_ROOM_FULL이다() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		Room room = service.createRoom(member("host"), GameMode.MULTI, 4);
		service.joinByInviteCode(guest("b"), "ABC234");
		service.joinByInviteCode(guest("c"), "ABC234");
		service.joinByInviteCode(guest("d"), "ABC234");

		assertThatThrownBy(() -> service.joinByInviteCode(guest("e"), "ABC234"))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.ROOM_FULL);
		assertThat(room.seats()).hasSize(room.maxPlayers());
	}

	@Test
	void 방장이_있는_방에_다섯_명이_동시에_들어와도_방장을_포함해_4명만_앉는다() throws Exception {
		for (int round = 0; round < 50; round++) {
			RoomRegistry roundRegistry = new RoomRegistry();
			RecordingRoomBroadcaster roundBroadcaster = new RecordingRoomBroadcaster();
			RoomService service = new RoomService(
					roundRegistry, codesInOrder("ABC234", "DEF567", "GHJ234", "KMN567"), roundBroadcaster, FIXED_CLOCK);
			Room room = service.createRoom(member("host"), GameMode.MULTI, 4);
			List<Principal> joiners = new ArrayList<>();
			List<Callable<Object>> tasks = new ArrayList<>();
			for (int i = 0; i < 5; i++) {
				Principal joiner = guest("p" + i);
				joiners.add(joiner);
				tasks.add(() -> service.joinByInviteCode(joiner, "ABC234"));
			}

			List<Object> results = runConcurrently(tasks);

			long joined = results.stream().filter(JoinResult.class::isInstance).count();
			long full = results.stream()
					.filter(r -> r instanceof ApiException e && e.errorCode() == ErrorCode.ROOM_FULL)
					.count();
			assertThat(joined).isEqualTo(3);
			assertThat(full).isEqualTo(2);
			assertThat(room.seats()).extracting(Seat::seat).containsExactly(0, 1, 2, 3);
			assertThat(roundBroadcaster.sent()).hasSize(3)
					.allSatisfy(sent -> assertThat(sent.type()).isEqualTo(RoomEvents.PLAYER_JOINED));

			// 못 들어간 사람은 방 배정이 풀려 있어 다른 방을 만들 수 있다.
			for (int i = 0; i < joiners.size(); i++) {
				if (results.get(i) instanceof ApiException) {
					Principal rejected = joiners.get(i);
					Room own = service.createRoom(rejected, GameMode.SINGLE);
					assertThat(own.seats().get(0).principal()).isEqualTo(rejected);
				}
			}
		}
	}

	@Test
	void PLAYER_JOINED는_자리가_바뀐_순서대로_나간다() throws Exception {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		service.createRoom(member("host"), GameMode.MULTI, 4);
		List<Callable<Object>> tasks = new ArrayList<>();
		for (int i = 0; i < 3; i++) {
			Principal joiner = guest("p" + i);
			tasks.add(() -> service.joinByInviteCode(joiner, "ABC234"));
		}

		runConcurrently(tasks);

		assertThat(sentOfType(RoomEvents.PLAYER_JOINED))
				.extracting(sent -> ((PlayerEventPayload) sent.payload()).seat())
				.containsExactly(1, 2, 3);
	}

	@Test
	void 같은_사람이_다시_들어오면_같은_자리를_돌려주고_PLAYER_JOINED는_다시_보내지_않는다() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		service.createRoom(member("host"), GameMode.MULTI, 4);
		Principal joiner = guest("b");
		JoinResult first = service.joinByInviteCode(joiner, "ABC234");

		JoinResult again = service.joinByInviteCode(joiner, "ABC234");

		assertThat(again).isEqualTo(first);
		assertThat(sentOfType(RoomEvents.PLAYER_JOINED)).hasSize(1);
	}

	@Test
	void 방장이_자기_방_초대_코드로_들어오면_0번_자리를_돌려준다() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		Principal host = member("host");
		Room room = service.createRoom(host, GameMode.MULTI, 4);

		JoinResult result = service.joinByInviteCode(host, "ABC234");

		assertThat(result).isEqualTo(new JoinResult(room.roomId(), 0));
		assertThat(broadcaster.sent()).isEmpty();
	}

	@Test
	void 같은_사람이_동시에_여러_번_들어와도_자리는_하나다() throws Exception {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		Room room = service.createRoom(member("host"), GameMode.MULTI, 4);
		Principal joiner = guest("b");

		List<Object> results = runConcurrently(10, () -> service.joinByInviteCode(joiner, "ABC234"));

		assertThat(results).allSatisfy(result -> assertThat(result).isEqualTo(new JoinResult(room.roomId(), 1)));
		assertThat(room.seats()).hasSize(2);
		assertThat(sentOfType(RoomEvents.PLAYER_JOINED)).hasSize(1);
	}

	@Test
	void 다른_방에_있는_사람이_들어오면_ALREADY_IN_ROOM이고_원래_방은_그대로다() {
		RoomService service = serviceWith(codesInOrder("ABC234", "DEF567"));
		Room target = service.createRoom(member("host"), GameMode.MULTI, 4);
		Principal busy = member("b");
		Room own = service.createRoom(busy, GameMode.MULTI, 4);

		assertThatThrownBy(() -> service.joinByInviteCode(busy, "ABC234"))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.ALREADY_IN_ROOM);
		assertThat(target.seats()).hasSize(1);
		assertThat(own.seats()).singleElement()
				.satisfies(seat -> assertThat(seat.principal()).isEqualTo(busy));
		assertThat(broadcaster.sent()).isEmpty();
	}

	@Test
	void 없는_초대_코드면_ROOM_NOT_FOUND() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		service.createRoom(member("host"), GameMode.MULTI, 4);

		assertThatThrownBy(() -> service.joinByInviteCode(guest("b"), "ZZZ999"))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.ROOM_NOT_FOUND);
	}

	@Test
	void 초대_코드는_대소문자를_바꾸지_않고_비교한다() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		service.createRoom(member("host"), GameMode.MULTI, 4);

		assertThatThrownBy(() -> service.joinByInviteCode(guest("b"), "abc234"))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.ROOM_NOT_FOUND);
	}

	@Test
	void 시작한_방이면_GAME_ALREADY_STARTED이고_그_사람은_다른_방에_들어갈_수_있다() {
		RoomService service = serviceWith(codesInOrder("ABC234", "DEF567"));
		Room room = service.createRoom(member("host"), GameMode.MULTI, 4);
		room.withLock(() -> {
			room.markPlaying();
			return null;
		});
		Principal late = member("b");

		Object result = catchResult(() -> service.joinByInviteCode(late, "ABC234"));

		assertThat(errorCodeOf(result)).isEqualTo(ErrorCode.GAME_ALREADY_STARTED);
		assertThat(service.createRoom(late, GameMode.MULTI, 4).inviteCode()).isEqualTo("DEF567");
	}

	@Test
	void 게임_중에_자기_방_코드로_다시_들어오면_원래_자리를_돌려준다() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		Room room = service.createRoom(member("host"), GameMode.MULTI, 4);
		Principal joiner = guest("b");
		service.joinByInviteCode(joiner, "ABC234");
		room.withLock(() -> {
			room.markPlaying();
			return null;
		});

		assertThat(service.joinByInviteCode(joiner, "ABC234")).isEqualTo(new JoinResult(room.roomId(), 1));
	}

	// ---- 퇴장 (F3-2) ----

	@Test
	void 나가면_자리가_비고_PLAYER_LEFT를_보내고_다른_방에_들어갈_수_있다() {
		RoomService service = serviceWith(codesInOrder("ABC234", "DEF567"));
		Room room = service.createRoom(member("host"), GameMode.MULTI, 4);
		Principal leaver = member("b");
		service.joinByInviteCode(leaver, "ABC234");
		broadcaster.clear();

		service.leave(leaver, room.roomId());

		assertThat(room.seats()).extracting(Seat::seat).containsExactly(0);
		assertThat(broadcaster.sent()).containsExactly(
				new Sent(room.roomId(), null, RoomEvents.PLAYER_LEFT, new PlayerEventPayload(1, leaver.nickname())));
		assertThat(service.createRoom(leaver, GameMode.MULTI, 4).inviteCode()).isEqualTo("DEF567");
	}

	@Test
	void 나간_사람이_같은_방에_다시_들어오면_새로_들어온_것으로_본다() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		Room room = service.createRoom(member("host"), GameMode.MULTI, 4);
		Principal joiner = guest("b");
		service.joinByInviteCode(joiner, "ABC234");
		service.leave(joiner, room.roomId());
		broadcaster.clear();

		JoinResult again = service.joinByInviteCode(joiner, "ABC234");

		assertThat(again).isEqualTo(new JoinResult(room.roomId(), 1));
		assertThat(sentOfType(RoomEvents.PLAYER_JOINED)).hasSize(1);
	}

	@Test
	void 참가자가_아닌_사람이_나가면_NOT_IN_ROOM() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		Room room = service.createRoom(member("host"), GameMode.MULTI, 4);

		assertThatThrownBy(() -> service.leave(guest("stranger"), room.roomId()))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.NOT_IN_ROOM);
		assertThat(room.seats()).hasSize(1);
		assertThat(broadcaster.sent()).isEmpty();
	}

	@Test
	void 이미_나간_사람이_또_나가면_NOT_IN_ROOM() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		Room room = service.createRoom(member("host"), GameMode.MULTI, 4);
		Principal leaver = guest("b");
		service.joinByInviteCode(leaver, "ABC234");
		service.leave(leaver, room.roomId());

		assertThatThrownBy(() -> service.leave(leaver, room.roomId()))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.NOT_IN_ROOM);
		assertThat(sentOfType(RoomEvents.PLAYER_LEFT)).hasSize(1);
	}

	@Test
	void 없는_방에서_나가면_ROOM_NOT_FOUND() {
		RoomService service = serviceWith(codesInOrder("ABC234"));

		assertThatThrownBy(() -> service.leave(guest("b"), "no-such-room"))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.ROOM_NOT_FOUND);
	}

	@Test
	void 다른_방에_있는_사람이_이_방에서_나가면_NOT_IN_ROOM이고_원래_방은_그대로다() {
		RoomService service = serviceWith(codesInOrder("ABC234", "DEF567"));
		Room target = service.createRoom(member("host"), GameMode.MULTI, 4);
		Principal other = member("b");
		Room own = service.createRoom(other, GameMode.MULTI, 4);

		assertThatThrownBy(() -> service.leave(other, target.roomId()))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.NOT_IN_ROOM);
		assertThat(own.seats()).hasSize(1);
	}

	@Test
	void 게임_중에_나가면_자리를_그대로_두고_이벤트도_보내지_않는다() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		Room room = service.createRoom(member("host"), GameMode.MULTI, 4);
		Principal player = guest("b");
		service.joinByInviteCode(player, "ABC234");
		room.withLock(() -> {
			room.markPlaying();
			return null;
		});
		broadcaster.clear();

		service.leave(player, room.roomId());

		assertThat(room.seats()).extracting(Seat::seat).containsExactly(0, 1);
		assertThat(broadcaster.sent()).isEmpty();
		Room solo = service.createRoom(player, GameMode.SINGLE);
		assertThat(registry.roomIdOfMember(player.identityKey(), GameMode.MULTI)).contains(room.roomId());
		assertThat(registry.roomIdOfMember(player.identityKey(), GameMode.SINGLE)).contains(solo.roomId());
	}

	@Test
	void 꽉_찬_방에서_한_명이_나가는_동안_두_명이_들어와도_4명을_넘지_않는다() throws Exception {
		for (int round = 0; round < 50; round++) {
			RoomRegistry roundRegistry = new RoomRegistry();
			RoomService service = new RoomService(
					roundRegistry, codesInOrder("ABC234"), new RecordingRoomBroadcaster(), FIXED_CLOCK);
			Room room = service.createRoom(member("host"), GameMode.MULTI, 4);
			Principal leaver = guest("b");
			service.joinByInviteCode(leaver, "ABC234");
			service.joinByInviteCode(guest("c"), "ABC234");
			service.joinByInviteCode(guest("d"), "ABC234");
			Principal firstLate = guest("e");
			Principal secondLate = guest("f");

			List<Object> results = runConcurrently(List.of(
					() -> {
						service.leave(leaver, room.roomId());
						return "left";
					},
					() -> service.joinByInviteCode(firstLate, "ABC234"),
					() -> service.joinByInviteCode(secondLate, "ABC234")));

			long joined = results.stream().filter(JoinResult.class::isInstance).count();
			assertThat(joined).isLessThanOrEqualTo(1);
			assertThat(room.seats()).hasSize((int) (3 + joined));
			assertThat(room.seats()).extracting(Seat::seat).doesNotHaveDuplicates();
		}
	}

	// ---- 방장 이어받기 (F3-3) ----

	/** instant()를 부를 때마다 1초씩 흐르는 시계. 들어온 순서를 joinedAt으로 구분하려고 쓴다. */
	private static final class TickingClock extends Clock {

		private Instant now = NOW;

		@Override
		public synchronized Instant instant() {
			Instant current = now;
			now = now.plusSeconds(1);
			return current;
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

	@Test
	void 방장이_나가면_가장_먼저_들어온_사람이_이어받고_PLAYER_LEFT_다음에_HOST_CHANGED를_보낸다() {
		RoomService service = new RoomService(registry, codesInOrder("ABC234"), broadcaster, new TickingClock());
		Principal host = member("host");
		Room room = service.createRoom(host, GameMode.MULTI, 4);
		Principal first = guest("b");
		Principal second = guest("c");
		service.joinByInviteCode(first, "ABC234");
		service.joinByInviteCode(second, "ABC234");
		service.leave(first, room.roomId());
		Principal reused = guest("d");
		service.joinByInviteCode(reused, "ABC234");
		broadcaster.clear();

		service.leave(host, room.roomId());

		// 1번 자리는 늦게 들어온 d가 다시 썼으므로, 2번 자리의 c가 가장 먼저 들어온 사람이다.
		assertThat(room.hostSeat()).isEqualTo(2);
		assertThat(broadcaster.sent()).containsExactly(
				new Sent(room.roomId(), null, RoomEvents.PLAYER_LEFT, new PlayerEventPayload(0, host.nickname())),
				new Sent(room.roomId(), null, RoomEvents.HOST_CHANGED, new HostChangedPayload(2)));
	}

	@Test
	void 방장이_아닌_사람이_나가면_방장은_그대로이고_HOST_CHANGED를_보내지_않는다() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		Room room = service.createRoom(member("host"), GameMode.MULTI, 4);
		Principal leaver = guest("b");
		service.joinByInviteCode(leaver, "ABC234");

		service.leave(leaver, room.roomId());

		assertThat(room.hostSeat()).isZero();
		assertThat(sentOfType(RoomEvents.HOST_CHANGED)).isEmpty();
	}

	@Test
	void 방장이_혼자_있다가_나가면_HOST_CHANGED를_보내지_않는다() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		Principal host = member("host");
		Room room = service.createRoom(host, GameMode.MULTI, 4);

		service.leave(host, room.roomId());

		assertThat(room.seats()).isEmpty();
		assertThat(sentOfType(RoomEvents.PLAYER_LEFT)).hasSize(1);
		assertThat(sentOfType(RoomEvents.HOST_CHANGED)).isEmpty();
	}

	@Test
	void 게임_중에_방장이_나가면_방장은_그대로다() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		Principal host = member("host");
		Room room = service.createRoom(host, GameMode.MULTI, 4);
		service.joinByInviteCode(guest("b"), "ABC234");
		room.withLock(() -> {
			room.markPlaying();
			return null;
		});
		broadcaster.clear();

		service.leave(host, room.roomId());

		assertThat(room.hostSeat()).isZero();
		assertThat(broadcaster.sent()).isEmpty();
	}

	@Test
	void 방장이_나갈_때_알림_전송이_실패해도_나가기는_성공하고_자리와_배정과_방장_이어받기가_끝나_있다() {
		RoomService service = serviceWith(codesInOrder("ABC234", "DEF567"));
		Principal host = member("host");
		Room room = service.createRoom(host, GameMode.MULTI, 4);
		service.joinByInviteCode(guest("b"), "ABC234");
		RoomService failingService = serviceFailingOn(RoomEvents.PLAYER_LEFT, RoomEvents.HOST_CHANGED);

		failingService.leave(host, room.roomId());

		assertThat(room.seats()).extracting(Seat::seat).containsExactly(1);
		assertThat(room.hostSeat()).isEqualTo(1);
		assertThat(service.createRoom(host, GameMode.MULTI, 4).inviteCode()).isEqualTo("DEF567");
	}

	@Test
	void PLAYER_LEFT_전송이_실패해도_HOST_CHANGED는_보낸다() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		Principal host = member("host");
		Room room = service.createRoom(host, GameMode.MULTI, 4);
		service.joinByInviteCode(guest("b"), "ABC234");
		FailingRoomBroadcaster failing = new FailingRoomBroadcaster(Set.of(RoomEvents.PLAYER_LEFT));
		RoomService failingService = new RoomService(registry, codesInOrder(), failing, FIXED_CLOCK);

		failingService.leave(host, room.roomId());

		assertThat(failing.delivered()).containsExactly(
				new Sent(room.roomId(), null, RoomEvents.HOST_CHANGED, new HostChangedPayload(1)));
	}

	@Test
	void 들어올_때_알림_전송이_실패해도_들어오기는_성공하고_자리가_생겨_있다() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		Room room = service.createRoom(member("host"), GameMode.MULTI, 4);
		RoomService failingService = serviceFailingOn(RoomEvents.PLAYER_JOINED);
		Principal joiner = guest("b");

		JoinResult result = failingService.joinByInviteCode(joiner, "ABC234");

		assertThat(result).isEqualTo(new JoinResult(room.roomId(), 1));
		assertThat(room.seatOf(joiner)).map(Seat::seat).hasValue(1);
	}

	// ---- 초대 링크 미리보기 ----

	@Test
	void 미리보기는_방장_닉네임과_인원과_최대_인원과_상태를_돌려준다() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		Principal host = member("host");
		service.createRoom(host, GameMode.MULTI, 4);
		service.joinByInviteCode(guest("b"), "ABC234");

		RoomPreviewResponse preview = service.preview("ABC234");

		assertThat(preview).isEqualTo(new RoomPreviewResponse(host.nickname(), 2, 4, RoomStatus.LOBBY));
	}

	@Test
	void 방장이_바뀌면_미리보기도_새_방장을_보여준다() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		Principal host = member("host");
		Room room = service.createRoom(host, GameMode.MULTI, 4);
		Principal next = guest("b");
		service.joinByInviteCode(next, "ABC234");
		service.leave(host, room.roomId());

		assertThat(service.preview("ABC234").hostNickname()).isEqualTo(next.nickname());
	}

	@Test
	void 시작한_방의_미리보기는_PLAYING_상태다() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		Room room = service.createRoom(member("host"), GameMode.MULTI, 4);
		room.withLock(() -> {
			room.markPlaying();
			return null;
		});

		assertThat(service.preview("ABC234").status()).isEqualTo(RoomStatus.PLAYING);
	}

	@Test
	void 없는_초대_코드의_미리보기는_ROOM_NOT_FOUND() {
		RoomService service = serviceWith(codesInOrder("ABC234"));

		assertThatThrownBy(() -> service.preview("ABC234"))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.ROOM_NOT_FOUND);
	}

	// ---- 로비 새로고침 복구 (#67) ----

	@Test
	@DisplayName("참가자면 action을 그 자리 번호로 실행해 결과를 돌려준다")
	void withMemberLockRunsTheActionWithTheRequesterSeatForAParticipant() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		Room room = service.createRoom(member("host"), GameMode.MULTI, 4);
		service.joinByInviteCode(guest("b"), "ABC234");

		int seat = service.withMemberLock(guest("b"), room.roomId(), s -> s);

		assertThat(seat).isEqualTo(1);
	}

	@Test
	@DisplayName("실제 조회처럼 RoomSnapshotPart와 같이 쓰면 그 자리 몫의 스냅샷을 돌려준다")
	void withMemberLockCombinedWithRoomSnapshotPartReturnsTheRoomSnapshot() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		Room room = service.createRoom(member("host"), GameMode.MULTI, 4);
		RoomSnapshotPart roomSnapshotPart = new RoomSnapshotPart(registry);

		RoomSnapshot snapshot = service.withMemberLock(member("host"), room.roomId(),
				seat -> (RoomSnapshot) roomSnapshotPart.snapshotFor(room.roomId(), seat));

		assertThat(snapshot.hostSeat()).isZero();
		assertThat(snapshot.mode()).isEqualTo(GameMode.MULTI);
		assertThat(snapshot.inviteCode()).isEqualTo("ABC234");
	}

	@Test
	@DisplayName("그 방 참가자가 아니면 NOT_IN_ROOM")
	void withMemberLockFailsForANonParticipant() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		Room room = service.createRoom(member("host"), GameMode.MULTI, 4);

		assertThatThrownBy(() -> service.withMemberLock(guest("stranger"), room.roomId(), seat -> seat))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.NOT_IN_ROOM);
	}

	@Test
	@DisplayName("모르는 방이면 ROOM_NOT_FOUND")
	void withMemberLockFailsForAnUnknownRoom() {
		RoomService service = serviceWith(codesInOrder("ABC234"));

		assertThatThrownBy(() -> service.withMemberLock(guest("host"), "no-such-room", seat -> seat))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.ROOM_NOT_FOUND);
	}

	@Test
	@DisplayName("정리된 방이면 ROOM_NOT_FOUND (방을 찾은 뒤 락을 잡기 전에 정리돼도 마찬가지)")
	void withMemberLockFailsForAClosedRoom() {
		RoomService service = serviceWith(codesInOrder("ABC234"));
		Room room = service.createRoom(guest("host"), GameMode.SINGLE);
		room.withLock(() -> {
			room.close();
			return null;
		});

		assertThatThrownBy(() -> service.withMemberLock(guest("host"), room.roomId(), seat -> seat))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.ROOM_NOT_FOUND);
	}

	private static Object catchResult(Callable<Object> task) {
		try {
			return task.call();
		} catch (Exception e) {
			return e;
		}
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

	private RoomService serviceFailingOn(String... failingTypes) {
		return new RoomService(registry, codesInOrder(), new FailingRoomBroadcaster(Set.of(failingTypes)),
				FIXED_CLOCK);
	}

	/** 정한 종류의 알림만 전송에 실패하는 상황을 흉내 낸다. 성공한 알림은 쌓아 둔다. */
	private static final class FailingRoomBroadcaster implements RoomBroadcaster {

		private final Set<String> failingTypes;
		private final List<Sent> delivered = new ArrayList<>();

		FailingRoomBroadcaster(Set<String> failingTypes) {
			this.failingTypes = failingTypes;
		}

		@Override
		public void toRoom(String roomId, String type, Object payload) {
			send(new Sent(roomId, null, type, payload));
		}

		@Override
		public void toSeat(String roomId, int seat, String type, Object payload) {
			send(new Sent(roomId, seat, type, payload));
		}

		private void send(Sent sent) {
			if (failingTypes.contains(sent.type())) {
				throw new IllegalStateException("전송 실패: " + sent.type());
			}
			delivered.add(sent);
		}

		List<Sent> delivered() {
			return List.copyOf(delivered);
		}
	}

	@Test
	void 같은_사람이_두_모드를_동시에_만들면_모드별로_한_방만_배정된다() throws Exception {
		var service = serviceWith(new RandomInviteCodeGenerator());
		var user = member("dual");
		var results = runConcurrently(List.of(
				() -> service.createRoom(user, GameMode.SINGLE),
				() -> service.createRoom(user, GameMode.MULTI, 4),
				() -> service.createRoom(user, GameMode.SINGLE),
				() -> service.createRoom(user, GameMode.MULTI, 4)));
		assertThat(results.stream().filter(Room.class::isInstance).map(Room.class::cast).map(Room::mode))
				.containsExactlyInAnyOrder(GameMode.SINGLE, GameMode.MULTI);
		assertThat(results.stream().filter(ApiException.class::isInstance).map(ApiException.class::cast)
				.map(ApiException::errorCode)).containsExactly(ErrorCode.ALREADY_IN_ROOM, ErrorCode.ALREADY_IN_ROOM);
	}

	@Test
	void onlyHostCanResizeAndSeatsSurviveShrinkingAndHostTransfer() {
		var service = serviceWith(codesInOrder("ABC234"));
		var host = member("host");
		var room = service.createRoom(host, GameMode.MULTI, 5);
		var id = room.roomId();
		for (int i = 1; i < 5; i++) {
			service.joinByInviteCode(guest("g" + i), room.inviteCode());
		}
		assertThatThrownBy(() -> service.joinByInviteCode(guest("g5"), room.inviteCode()))
				.satisfies(e -> assertThat(errorCodeOf(e)).isEqualTo(ErrorCode.ROOM_FULL));
		assertThatThrownBy(() -> service.changeCapacity(guest("g1"), id, 10))
				.satisfies(e -> assertThat(errorCodeOf(e)).isEqualTo(ErrorCode.NOT_HOST));
		assertThatThrownBy(() -> service.changeCapacity(host, id, 4))
				.satisfies(e -> assertThat(errorCodeOf(e)).isEqualTo(ErrorCode.INVALID_REQUEST));
		service.leave(guest("g1"), id);
		service.leave(guest("g2"), id);
		service.changeCapacity(host, id, 3);
		assertThat(service.preview(room.inviteCode()).maxPlayers()).isEqualTo(3);
		assertThat(room.seats()).extracting(Seat::seat).containsExactly(0, 3, 4);
		service.leave(host, id);
		service.changeCapacity(guest("g3"), id, 2);
		service.changeCapacity(guest("g3"), id, 6);
		assertThat(service.joinByInviteCode(guest("g5"), room.inviteCode()).seat()).isZero();
		assertThat(sentOfType(RoomEvents.LOBBY_CHANGED)).hasSize(3);
	}
}
