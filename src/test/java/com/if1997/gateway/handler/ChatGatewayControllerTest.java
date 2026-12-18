package com.if1997.gateway.handler;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.converter.MessageConversionException;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.chat.service.ChatService;
import com.if1997.gateway.dto.request.ChatMessageRequest;
import com.if1997.gateway.transport.ErrorEventSender;
import com.if1997.gateway.transport.GatewayUser;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

class ChatGatewayControllerTest {

	private static final Principal PERSON = new Principal(PrincipalType.GUEST, "id-1", "손님");
	private static final GatewayUser USER = new GatewayUser(PERSON, "room-1");

	private ChatService chatService;
	private ErrorEventSender errorEventSender;
	private ChatGatewayController controller;

	@BeforeEach
	void setUp() {
		chatService = mock(ChatService.class);
		errorEventSender = mock(ErrorEventSender.class);
		controller = new ChatGatewayController(chatService, errorEventSender, new SimpleMeterRegistry());
	}

	@Test
	@DisplayName("채팅이 오면 보낸 사람과 방과 내용을 ChatService에 넘긴다")
	void chat_delegatesToChatService_whenUserIsAuthenticated() {
		controller.chat("room-1", new ChatMessageRequest("안녕"), USER);

		verify(chatService).send(PERSON, "room-1", "안녕");
		verifyNoInteractions(errorEventSender);
	}

	@Test
	@DisplayName("ChatService가 거절하면 보낸 사람에게 ERROR로 돌려준다")
	void chat_sendsErrorEvent_whenChatServiceRejects() {
		doThrow(new ApiException(ErrorCode.CHAT_RATE_LIMITED)).when(chatService).send(any(), any(), any());

		controller.chat("room-1", new ChatMessageRequest("안녕"), USER);

		verify(errorEventSender).send(USER, "room-1", ErrorCode.CHAT_RATE_LIMITED,
				ErrorCode.CHAT_RATE_LIMITED.defaultMessage());
	}

	@Test
	@DisplayName("본문이 비어 있으면 text를 null로 넘겨 ChatService가 거절하게 한다")
	void chat_passesNullText_whenRequestIsNull() {
		controller.chat("room-1", null, USER);

		verify(chatService).send(PERSON, "room-1", null);
	}

	@Test
	@DisplayName("인증된 사용자가 아니면 ChatService를 부르지 않는다")
	void chat_doesNothing_whenPrincipalIsNotGatewayUser() {
		controller.chat("room-1", new ChatMessageRequest("안녕"), () -> "other");

		verify(chatService, never()).send(any(), any(), any());
		verifyNoInteractions(errorEventSender);
	}

	@Test
	@DisplayName("본문을 읽을 수 없으면 roomId 없이 INVALID_REQUEST로 돌려준다")
	void handleUnreadableBody_sendsInvalidRequest_whenConversionFails() {
		controller.handleUnreadableBody(new MessageConversionException("bad"), USER);

		verify(errorEventSender).send(eq(USER), eq(null), eq(ErrorCode.INVALID_REQUEST), any());
	}

	@Test
	void 다른_방으로_보낸_채팅은_전달하지_않는다() {
		controller.chat("room-2", new ChatMessageRequest("다른방"), USER);
		verifyNoInteractions(chatService);
		verify(errorEventSender).send(eq(USER), eq("room-1"), eq(ErrorCode.NOT_IN_ROOM), any());
	}
}
