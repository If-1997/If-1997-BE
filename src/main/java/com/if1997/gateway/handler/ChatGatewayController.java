package com.if1997.gateway.handler;

import java.security.Principal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageExceptionHandler;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.stereotype.Controller;

import io.micrometer.core.instrument.MeterRegistry;

import com.if1997.domain.chat.service.ChatService;
import com.if1997.gateway.dto.request.ChatMessageRequest;
import com.if1997.gateway.transport.ErrorEventSender;
import com.if1997.gateway.transport.GatewayUser;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

/**
 * 채팅의 WebSocket 입구 (F2-3). 클라이언트가 /app/rooms/{roomId}/chat으로 보내면 ChatService(11)로 넘긴다.
 * 검사와 방 전체 알림(CHAT)은 ChatService가 한다. 여기서는 누가 보냈는지 알려 주고,
 * 거절(ApiException)을 보낸 사람에게만 ERROR로 돌려준다. 오류가 나도 연결은 끊지 않는다.
 * 예상하지 못한 예외는 잡지 않는다. 숨기지 않고 서버 로그에 남게 두기 위해서다.
 */
@Controller
public class ChatGatewayController {

	private static final Logger log = LoggerFactory.getLogger(ChatGatewayController.class);

	private final ChatService chatService;
	private final ErrorEventSender errorEventSender;
	private final MeterRegistry registry;

	public ChatGatewayController(ChatService chatService, ErrorEventSender errorEventSender, MeterRegistry registry) {
		this.chatService = chatService;
		this.errorEventSender = errorEventSender;
		this.registry = registry;
		// 0으로 미리 등록해 둔다 — 안 그러면 첫 발생이 Prometheus increase()에 안 잡힌다(AI 리뷰 지적).
		registry.counter("chat.unauthenticated");
	}

	@MessageMapping("/rooms/{roomId}/chat")
	public void chat(@DestinationVariable String roomId, ChatMessageRequest request, Principal principal) {
		if (!(principal instanceof GatewayUser user)) {
			registry.counter("chat.unauthenticated").increment();
			log.warn("인증되지 않은 연결에서 채팅이 왔습니다: roomId={}", roomId);
			return;
		}
		if (!roomId.equals(user.roomId())) {
			errorEventSender.send(user, user.roomId(), ErrorCode.NOT_IN_ROOM, "참여 중인 방이 아닙니다.");
			return;
		}
		try {
			chatService.send(user.principal(), roomId, request == null ? null : request.text());
		} catch (ApiException e) {
			errorEventSender.send(user, roomId, e.errorCode(), e.getMessage());
		}
	}

	/** 본문이 JSON이 아니거나 모양이 맞지 않을 때. 방을 알 수 없으므로 roomId는 null이다. */
	@MessageExceptionHandler(MessageConversionException.class)
	public void handleUnreadableBody(MessageConversionException e, Principal principal) {
		if (principal instanceof GatewayUser user) {
			errorEventSender.send(user, null, ErrorCode.INVALID_REQUEST, "요청 본문을 읽을 수 없습니다.");
		}
	}
}
