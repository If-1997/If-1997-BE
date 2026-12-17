package com.if1997.gateway.transport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.room.service.Room;
import com.if1997.domain.room.service.RoomRegistry;

/** 스프링을 띄우지 않고, 구독 요청 메시지를 직접 만들어 허용 목록 검사만 확인한다. */
class SubscriptionAuthorizationInterceptorTest {

	private RoomRegistry roomRegistry;
	private SubscriptionAuthorizationInterceptor interceptor;
	private Principal host;
	private Room room;

	@BeforeEach
	void setUp() {
		roomRegistry = new RoomRegistry();
		interceptor = new SubscriptionAuthorizationInterceptor(roomRegistry);
		host = new Principal(PrincipalType.GUEST, UUID.randomUUID().toString(), "방장");
		room = Room.create(UUID.randomUUID().toString(), null, GameMode.SINGLE, host, Instant.now(), 1);
		roomRegistry.save(room);
	}

	private Message<byte[]> subscribe(Principal user, String destination) {
		StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
		accessor.setSessionId("session-1");
		accessor.setSubscriptionId("sub-0");
		accessor.setDestination(destination);
		if (user != null) {
			accessor.setUser(new GatewayUser(user, room.roomId()));
		}
		accessor.setLeaveMutable(true);
		return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
	}

	@Test
	@DisplayName("자기 방의 토픽은 구독할 수 있다")
	void preSend_allows_whenUserSubscribesOwnRoomTopic() {
		Message<byte[]> message = subscribe(host, "/topic/rooms/" + room.roomId());

		assertThat(interceptor.preSend(message, null)).isSameAs(message);
	}

	@Test
	@DisplayName("자리가 없는 방의 토픽은 구독할 수 없다")
	void preSend_rejects_whenUserIsNotSeatedInRoom() {
		Principal stranger = new Principal(PrincipalType.GUEST, UUID.randomUUID().toString(), "낯선사람");

		assertThatThrownBy(() -> interceptor.preSend(subscribe(stranger, "/topic/rooms/" + room.roomId()), null))
				.isInstanceOf(MessagingException.class);
	}

	@Test
	@DisplayName("없는 방의 토픽은 구독할 수 없다")
	void preSend_rejects_whenRoomDoesNotExist() {
		assertThatThrownBy(() -> interceptor.preSend(subscribe(host, "/topic/rooms/no-such-room"), null))
				.isInstanceOf(MessagingException.class);
	}

	@Test
	@DisplayName("내 개인 이벤트 큐는 구독할 수 있다")
	void preSend_allows_whenUserSubscribesUserEventsQueue() {
		assertThatCode(() -> interceptor.preSend(subscribe(host, "/user/queue/events"), null))
				.doesNotThrowAnyException();
	}

	@Test
	@DisplayName("허용 목록에 없는 목적지는 구독할 수 없다")
	void preSend_rejects_whenDestinationIsNotAllowed() {
		String roomId = room.roomId();

		assertThatThrownBy(() -> interceptor.preSend(subscribe(host, "/topic/other"), null))
				.isInstanceOf(MessagingException.class);
		assertThatThrownBy(() -> interceptor.preSend(subscribe(host, "/queue/events-userabc"), null))
				.isInstanceOf(MessagingException.class);
		assertThatThrownBy(() -> interceptor.preSend(subscribe(host, "/topic/rooms/" + roomId + "/extra"), null))
				.isInstanceOf(MessagingException.class);
		assertThatThrownBy(() -> interceptor.preSend(subscribe(host, "/topic/rooms/"), null))
				.isInstanceOf(MessagingException.class);
	}

	@Test
	@DisplayName("목적지가 없는 구독은 거절한다")
	void preSend_rejects_whenDestinationIsMissing() {
		assertThatThrownBy(() -> interceptor.preSend(subscribe(host, null), null))
				.isInstanceOf(MessagingException.class);
	}

	@Test
	@DisplayName("사용자 정보가 없는 구독은 거절한다")
	void preSend_rejects_whenUserIsMissing() {
		assertThatThrownBy(() -> interceptor.preSend(subscribe(null, "/topic/rooms/" + room.roomId()), null))
				.isInstanceOf(MessagingException.class);
	}

	@Test
	@DisplayName("구독이 아닌 명령은 검사하지 않고 그대로 통과시킨다")
	void preSend_passesThrough_whenCommandIsNotSubscribe() {
		StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
		accessor.setDestination("/app/rooms/anything/chat");
		accessor.setLeaveMutable(true);
		Message<byte[]> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

		assertThat(interceptor.preSend(message, null)).isSameAs(message);
	}

	@Test
	void 두_방_모두_본인_자리여도_현재_연결과_다른_방을_구독할_수_없다() {
		var other = Room.create("other", "ABC234", GameMode.MULTI, host, Instant.now(), 4);
		roomRegistry.save(other);
		assertThat(roomRegistry.canSubscribe(other.roomId(), host)).isTrue();
		assertThatThrownBy(() -> interceptor.preSend(subscribe(host, "/topic/rooms/other"), null))
				.isInstanceOf(MessagingException.class);
	}
}
