package com.if1997.gateway.transport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;

import com.if1997.domain.room.service.RoomRegistry;

/** 클라이언트가 /app/ 밖으로 직접 발행하는 것을 막는지 확인한다. */
class SendDestinationRestrictionTest {

	private final SubscriptionAuthorizationInterceptor interceptor =
			new SubscriptionAuthorizationInterceptor(new RoomRegistry());

	private static Message<byte[]> send(String destination) {
		StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
		accessor.setSessionId("session-1");
		accessor.setDestination(destination);
		accessor.setLeaveMutable(true);
		return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
	}

	@Test
	@DisplayName("/app/ 아래로 보내는 메시지는 통과한다")
	void preSend_allows_whenSendTargetsAppDestination() {
		Message<byte[]> message = send("/app/rooms/room-1/chat");

		assertThat(interceptor.preSend(message, null)).isSameAs(message);
	}

	@Test
	@DisplayName("방 토픽으로 직접 보내면 거절한다")
	void preSend_rejects_whenSendTargetsRoomTopic() {
		assertThatThrownBy(() -> interceptor.preSend(send("/topic/rooms/room-1"), null))
				.isInstanceOf(MessagingException.class);
	}

	@Test
	@DisplayName("다른 사람의 개인 큐로 직접 보내면 거절한다")
	void preSend_rejects_whenSendTargetsUserQueue() {
		assertThatThrownBy(() -> interceptor.preSend(send("/user/GUEST:abc/queue/events"), null))
				.isInstanceOf(MessagingException.class);
		assertThatThrownBy(() -> interceptor.preSend(send("/queue/events"), null))
				.isInstanceOf(MessagingException.class);
	}

	@Test
	@DisplayName("목적지가 없는 발행은 거절한다")
	void preSend_rejects_whenSendHasNoDestination() {
		assertThatThrownBy(() -> interceptor.preSend(send(null), null)).isInstanceOf(MessagingException.class);
	}

	@Test
	@DisplayName("/app으로 시작하지만 /app/ 아래가 아닌 목적지는 거절한다")
	void preSend_rejects_whenDestinationOnlySharesAppPrefix() {
		assertThatThrownBy(() -> interceptor.preSend(send("/application/x"), null))
				.isInstanceOf(MessagingException.class);
	}
}
