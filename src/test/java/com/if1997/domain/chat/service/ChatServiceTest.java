package com.if1997.domain.chat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.fake.RecordingRoomBroadcaster;
import com.if1997.contract.fake.RecordingRoomBroadcaster.Sent;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.contract.room.RoomCloseListener;
import com.if1997.domain.chat.dto.event.ChatPayload;
import com.if1997.domain.chat.event.ChatEvents;
import com.if1997.domain.room.invite.RandomInviteCodeGenerator;
import com.if1997.domain.room.service.Room;
import com.if1997.domain.room.service.RoomRegistry;
import com.if1997.domain.room.service.RoomService;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

class ChatServiceTest {

	private static final Principal HOST = new Principal(PrincipalType.USER, "1", "방장");

	private static final Instant NOW = Instant.parse("2026-12-13T06:00:00Z");

	private final TestClock clock = new TestClock(NOW);
	private final RoomRegistry roomRegistry = new RoomRegistry();
	private final RecordingRoomBroadcaster broadcaster = new RecordingRoomBroadcaster();
	private final List<RoomCloseListener> closeListeners = new ArrayList<>();
	private final RoomService roomService = new RoomService(roomRegistry, new RandomInviteCodeGenerator(),
			broadcaster, clock, () -> List.copyOf(closeListeners));
	private final ChatService chatService = new ChatService(roomRegistry, broadcaster, clock, new SimpleMeterRegistry());
	private ExecutorService executor;

	ChatServiceTest() {
		closeListeners.add(chatService);
	}

	@AfterEach
	void tearDown() {
		if (executor != null) {
			executor.shutdownNow();
		}
	}

	@Test
	void 같이_하기_대기실에서_보내면_방_전체에_CHAT이_한_번_나가고_버퍼에_남는다() {
		Room room = multiRoom(2);

		ChatPayload sent = chatService.send(guest("1"), room.roomId(), "  삐삐 왔어?  ");

		ChatPayload expected = new ChatPayload(1, "손님1", "삐삐 왔어?", NOW.toEpochMilli());
		assertThat(sent).isEqualTo(expected);
		assertThat(chats()).containsExactly(new Sent(room.roomId(), null, ChatEvents.CHAT, expected));
		assertThat(chatService.snapshotFor(room.roomId(), 0)).isEqualTo(List.of(expected));
	}

	@Test
	void 게임_중에도_보낼_수_있다() {
		Room room = multiRoom(2);
		room.withLock(() -> {
			roomService.markPlaying(room);
			return null;
		});

		chatService.send(HOST, room.roomId(), "지금 사요");

		assertThat(chats()).hasSize(1);
	}

	@Test
	@DisplayName("멀티가 끝나면 사라진 방의 채팅을 ROOM_NOT_FOUND로 거절한다")
	void rejectsChatAfterMultiplayerRoomCloses() {
		Room room = multiRoom(2);
		room.withLock(() -> {
			roomService.markPlaying(room);
			roomService.finishGame(room, () -> {});
			return null;
		});

		assertRejected(() -> chatService.send(HOST, room.roomId(), "수고했어요"), ErrorCode.ROOM_NOT_FOUND);
		assertThat(chats()).isEmpty();
	}

	@Test
	void 혼자_하기에서는_INVALID_REQUEST로_거절한다() {
		Room room = roomService.createRoom(guest("0"), GameMode.SINGLE);

		assertRejected(() -> chatService.send(guest("0"), room.roomId(), "안녕"), ErrorCode.INVALID_REQUEST);
		assertThat(chats()).isEmpty();
	}

	@Test
	void 참가자가_아니면_NOT_IN_ROOM_방이_없으면_ROOM_NOT_FOUND() {
		Room room = multiRoom(2);

		assertRejected(() -> chatService.send(guest("9"), room.roomId(), "안녕"), ErrorCode.NOT_IN_ROOM);
		assertRejected(() -> chatService.send(guest("0"), "no-such-room", "안녕"), ErrorCode.ROOM_NOT_FOUND);
		assertThat(chats()).isEmpty();
	}

	@Test
	void 공백을_뺀_200자까지는_보내고_201자는_INVALID_REQUEST() {
		Room room = multiRoom(2);
		String max = "가".repeat(200);

		chatService.send(HOST, room.roomId(), " " + max + " ");
		clock.advance(Duration.ofSeconds(1));

		assertRejected(() -> chatService.send(HOST, room.roomId(), max + "나"), ErrorCode.INVALID_REQUEST);
		assertThat(chats()).hasSize(1);
	}

	@Test
	void 이모지처럼_두_칸을_쓰는_글자도_한_글자로_센다() {
		Room room = multiRoom(2);

		chatService.send(HOST, room.roomId(), "😀".repeat(200));

		assertThat(chats()).hasSize(1);
	}

	@Test
	void 비었거나_공백뿐이면_INVALID_REQUEST() {
		Room room = multiRoom(2);

		assertRejected(() -> chatService.send(HOST, room.roomId(), null), ErrorCode.INVALID_REQUEST);
		assertRejected(() -> chatService.send(HOST, room.roomId(), " \n\t "), ErrorCode.INVALID_REQUEST);
		assertThat(chats()).isEmpty();
	}

	@Test
	void 한_자리가_1초_안에_3번째를_보내면_CHAT_RATE_LIMITED이고_1초가_지나면_다시_보낼_수_있다() {
		Room room = multiRoom(2);

		chatService.send(HOST, room.roomId(), "하나");
		clock.advance(Duration.ofMillis(500));
		chatService.send(HOST, room.roomId(), "둘");
		clock.advance(Duration.ofMillis(499));
		assertRejected(() -> chatService.send(HOST, room.roomId(), "셋"), ErrorCode.CHAT_RATE_LIMITED);

		clock.advance(Duration.ofMillis(1));
		chatService.send(HOST, room.roomId(), "넷");

		assertThat(chats()).extracting(sent -> ((ChatPayload) sent.payload()).text())
				.containsExactly("하나", "둘", "넷");
	}

	@Test
	void 속도_제한은_사람마다_따로_센다() {
		Room room = multiRoom(2);

		chatService.send(HOST, room.roomId(), "하나");
		chatService.send(HOST, room.roomId(), "둘");
		chatService.send(guest("1"), room.roomId(), "나도");

		assertThat(chats()).hasSize(3);
	}

	@Test
	void 나간_자리에_새로_앉은_사람은_앞사람의_전송_기록을_물려받지_않는다() {
		Room room = multiRoom(3);
		chatService.send(guest("1"), room.roomId(), "하나");
		chatService.send(guest("1"), room.roomId(), "둘");
		roomService.leave(guest("1"), room.roomId());

		roomService.joinByInviteCode(guest("7"), room.inviteCode());
		assertThat(room.seatOf(guest("7")).orElseThrow().seat()).isEqualTo(1);
		chatService.send(guest("7"), room.roomId(), "처음 왔어요");

		assertThat(chats()).extracting(sent -> ((ChatPayload) sent.payload()).text())
				.containsExactly("하나", "둘", "처음 왔어요");
	}

	@Test
	void 나갔다가_다른_자리로_다시_들어와도_속도_제한은_이어진다() {
		Room room = multiRoom(3);
		chatService.send(guest("1"), room.roomId(), "하나");
		chatService.send(guest("1"), room.roomId(), "둘");
		roomService.leave(guest("1"), room.roomId());
		roomService.joinByInviteCode(guest("7"), room.inviteCode());

		roomService.joinByInviteCode(guest("1"), room.inviteCode());
		assertThat(room.seatOf(guest("1")).orElseThrow().seat()).isEqualTo(3);

		assertRejected(() -> chatService.send(guest("1"), room.roomId(), "셋"), ErrorCode.CHAT_RATE_LIMITED);
	}

	@Test
	void 잘못된_메시지는_전송_횟수에_세지_않는다() {
		Room room = multiRoom(2);

		chatService.send(HOST, room.roomId(), "하나");
		assertRejected(() -> chatService.send(HOST, room.roomId(), " "), ErrorCode.INVALID_REQUEST);
		chatService.send(HOST, room.roomId(), "둘");

		assertThat(chats()).hasSize(2);
	}

	@Test
	void 메시지가_51개가_되면_스냅샷에는_최근_50개만_오래된_순으로_남는다() {
		Room room = multiRoom(2);
		for (int i = 1; i <= 51; i++) {
			chatService.send(HOST, room.roomId(), "메시지" + i);
			clock.advance(Duration.ofSeconds(1));
		}

		@SuppressWarnings("unchecked")
		List<ChatPayload> snapshot = (List<ChatPayload>) chatService.snapshotFor(room.roomId(), 1);

		assertThat(snapshot).hasSize(50);
		assertThat(snapshot.get(0).text()).isEqualTo("메시지2");
		assertThat(snapshot.get(49).text()).isEqualTo("메시지51");
	}

	@Test
	void 스냅샷_키는_chat이고_채팅이_없던_방은_빈_목록이다() {
		Room room = multiRoom(2);

		assertThat(chatService.key()).isEqualTo("chat");
		assertThat(chatService.snapshotFor(room.roomId(), 0)).isEqualTo(List.of());
	}

	@Test
	void 방이_정리되면_그_방의_채팅이_사라진다() {
		Room room = multiRoom(1);
		chatService.send(HOST, room.roomId(), "혼자네");

		roomService.leave(HOST, room.roomId());

		assertThat(chatService.recentMessages(room.roomId())).isEmpty();
		assertRejected(() -> chatService.send(HOST, room.roomId(), "다시"), ErrorCode.ROOM_NOT_FOUND);
	}

	@Test
	void 한_자리가_동시에_여러_개를_보내도_1초_안에는_2개만_나간다() throws Exception {
		Room room = multiRoom(2);
		int attempts = 20;
		executor = Executors.newFixedThreadPool(attempts);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<Boolean>> results = new ArrayList<>();
		for (int i = 0; i < attempts; i++) {
			String text = "동시" + i;
			results.add(executor.submit(() -> {
				start.await();
				try {
					chatService.send(HOST, room.roomId(), text);
					return true;
				} catch (ApiException e) {
					assertThat(e.errorCode()).isEqualTo(ErrorCode.CHAT_RATE_LIMITED);
					return false;
				}
			}));
		}

		start.countDown();
		int accepted = 0;
		for (Future<Boolean> result : results) {
			if (result.get(5, TimeUnit.SECONDS)) {
				accepted++;
			}
		}

		assertThat(accepted).isEqualTo(2);
		assertThat(chats()).hasSize(2);
		assertThat(chatService.recentMessages(room.roomId())).hasSize(2);
	}

	private Room multiRoom(int players) {
		Room room = roomService.createRoom(HOST, GameMode.MULTI, 4);
		for (int i = 1; i < players; i++) {
			roomService.joinByInviteCode(guest(String.valueOf(i)), room.inviteCode());
		}
		return room;
	}

	private static Principal guest(String id) {
		return new Principal(PrincipalType.GUEST, id, "손님" + id);
	}

	private List<Sent> chats() {
		return broadcaster.sent().stream().filter(sent -> ChatEvents.CHAT.equals(sent.type())).toList();
	}

	private static void assertRejected(Runnable action, ErrorCode code) {
		assertThatThrownBy(action::run)
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.errorCode()).isEqualTo(code));
	}

	/** 테스트에서 직접 돌리는 시계. */
	private static final class TestClock extends Clock {

		private final AtomicReference<Instant> now;

		TestClock(Instant start) {
			this.now = new AtomicReference<>(start);
		}

		void advance(Duration duration) {
			now.updateAndGet(current -> current.plus(duration));
		}

		@Override
		public Instant instant() {
			return now.get();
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
}
