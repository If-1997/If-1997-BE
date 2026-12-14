package com.if1997.gateway;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;

import com.if1997.contract.model.Principal;
import com.if1997.room.Room;
import com.if1997.room.RoomRegistry;

/**
 * 클라이언트가 보내는 STOMP 명령 중 구독(SUBSCRIBE)과 발행(SEND)을 허용 목록으로 검사한다 (F2-1).
 *
 * 발행: 클라이언트는 /app/ 아래로만 보낼 수 있다. 스프링의 단순 브로커는 클라이언트가 /topic이나 /user로 직접 보낸
 * 메시지를 그대로 구독자에게 전달하므로, 막지 않으면 누구나 방 전체에 가짜 이벤트(CHAT, PHASE_CHANGED 등)를
 * 뿌릴 수 있다. 서버 이벤트는 서버 코드(SimpMessagingTemplate)만 보낸다.
 *
 * 구독: 허용되는 목적지는 두 가지뿐이고, 나머지는 모두 거절한다.
 * - /topic/rooms/{roomId}: 그 방에 자리가 있는 사람만
 * - /user/queue/events: 연결된 사람 누구나 (서버가 이 사람 몫으로만 보낸다)
 *
 * 거절은 예외로 한다. 예외가 나면 그 구독은 만들어지지 않고, 클라이언트는 STOMP ERROR 프레임을 받는다.
 * 방이 없는 것, 정리된 것, 참가자가 아닌 것은 같은 오류로 돌려서 방이 있는지 알아낼 수 없게 한다.
 * 구독 뒤에 방을 나간 사람의 구독은 이 검사로 끊기지 않는다 (알려진 한계).
 */
public class SubscriptionAuthorizationInterceptor implements ChannelInterceptor {

	static final String CLIENT_SEND_PREFIX = "/app/";
	static final String USER_EVENTS_DESTINATION = "/user/queue/events";
	private static final Pattern ROOM_TOPIC = Pattern.compile("^/topic/rooms/([^/]+)$");

	private final RoomRegistry roomRegistry;

	public SubscriptionAuthorizationInterceptor(RoomRegistry roomRegistry) {
		this.roomRegistry = roomRegistry;
	}

	@Override
	public Message<?> preSend(Message<?> message, MessageChannel channel) {
		StompHeaderAccessor accessor = StompHeaderAccessor.wrap(message);
		if (StompCommand.SUBSCRIBE.equals(accessor.getCommand())) {
			authorize(accessor);
		} else if (StompCommand.SEND.equals(accessor.getCommand())) {
			String destination = accessor.getDestination();
			if (destination == null || !destination.startsWith(CLIENT_SEND_PREFIX)) {
				throw new MessagingException("이 목적지로는 보낼 수 없습니다.");
			}
		}
		return message;
	}

	private void authorize(StompHeaderAccessor accessor) {
		if (!(accessor.getUser() instanceof GatewayUser user)) {
			throw reject("UNAUTHENTICATED");
		}
		String destination = accessor.getDestination();
		if (destination == null) {
			throw reject("INVALID_REQUEST");
		}
		if (USER_EVENTS_DESTINATION.equals(destination)) {
			return;
		}
		Matcher roomTopic = ROOM_TOPIC.matcher(destination);
		if (roomTopic.matches() && isSeatedIn(roomTopic.group(1), user.principal())) {
			return;
		}
		throw reject("NOT_IN_ROOM");
	}

	private boolean isSeatedIn(String roomId, Principal principal) {
		Optional<Room> room = roomRegistry.findById(roomId);
		return room.isPresent() && !room.get().isClosed() && room.get().seatOf(principal).isPresent();
	}

	private static MessagingException reject(String code) {
		return new MessagingException("구독할 수 없습니다. (" + code + ")");
	}
}
