package com.if1997.domain.room.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;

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
import com.if1997.gateway.transport.GatewayUser;
import com.if1997.gateway.transport.SubscriptionAuthorizationInterceptor;

/**
 * 정리된 방은 자리가 남아 있어도 구독할 수 없다는 것을 확인한다.
 * Room.close()가 패키지 전용이라 이 테스트는 room 패키지에 둔다.
 */
class ClosedRoomSubscriptionTest {

	private static Message<byte[]> subscribe(Principal user, String destination) {
		StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
		accessor.setSessionId("session-1");
		accessor.setSubscriptionId("sub-0");
		accessor.setDestination(destination);
		accessor.setUser(new GatewayUser(user, destination.substring("/topic/rooms/".length())));
		accessor.setLeaveMutable(true);
		return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
	}

	@Test
	@DisplayName("정리된 방은 자리가 남아 있어도 구독이 거절된다")
	void preSend_rejects_whenRoomIsClosedButSeatRemains() {
		RoomRegistry roomRegistry = new RoomRegistry();
		Principal host = new Principal(PrincipalType.GUEST, UUID.randomUUID().toString(), "방장");
		Room room = Room.create(UUID.randomUUID().toString(), null, GameMode.SINGLE, host, Instant.now(), 1);
		roomRegistry.save(room);
		SubscriptionAuthorizationInterceptor interceptor = new SubscriptionAuthorizationInterceptor(roomRegistry);
		Message<byte[]> beforeClose = subscribe(host, "/topic/rooms/" + room.roomId());
		assertThat(interceptor.preSend(beforeClose, null)).isSameAs(beforeClose);

		room.withLock(() -> {
			room.close();
			return null;
		});

		assertThatThrownBy(() -> interceptor.preSend(subscribe(host, "/topic/rooms/" + room.roomId()), null))
				.isInstanceOf(MessagingException.class);
	}
}
