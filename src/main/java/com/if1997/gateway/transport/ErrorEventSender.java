package com.if1997.gateway.transport;

import java.time.Clock;

import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import com.if1997.gateway.dto.event.EventEnvelope;
import com.if1997.global.exception.ErrorCode;
import com.if1997.global.exception.ErrorResponse;

/**
 * 보낸 사람 한 명에게 ERROR 이벤트를 /user/queue/events로 돌려준다 (F2-3).
 * 봉투는 다른 이벤트와 같고 payload만 REST 오류와 같은 { code, message }다.
 * ERROR는 클라이언트의 요청 하나에 대한 답이라 번호를 세지 않고 seq는 늘 0이다.
 * 방을 알 수 없는 요청(본문을 읽지 못한 경우 등)은 roomId가 null이다.
 */
@Component
public class ErrorEventSender {

	static final String ERROR_TYPE = "ERROR";

	private final SimpMessagingTemplate template;
	private final Clock clock;

	public ErrorEventSender(SimpMessagingTemplate template, Clock clock) {
		this.template = template;
		this.clock = clock;
	}

	public void send(GatewayUser user, String roomId, ErrorCode code, String message) {
		EventEnvelope envelope = new EventEnvelope(ERROR_TYPE, roomId, 0, clock.millis(), ErrorResponse.of(code, message));
		template.convertAndSendToUser(user.getName(), GatewayDestinations.USER_EVENTS_QUEUE, envelope);
	}
}
