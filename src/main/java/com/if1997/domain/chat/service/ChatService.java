package com.if1997.domain.chat.service;

import static com.if1997.global.notification.RoomNotifications.notifyRoom;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import org.springframework.stereotype.Service;

import io.micrometer.core.instrument.MeterRegistry;

import com.if1997.contract.event.RoomBroadcaster;
import com.if1997.contract.game.SnapshotPart;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.Seat;
import com.if1997.contract.room.RoomAccess;
import com.if1997.contract.room.RoomCloseListener;
import com.if1997.contract.room.RoomContext;
import com.if1997.domain.chat.dto.event.ChatPayload;
import com.if1997.domain.chat.event.ChatEvents;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

/**
 * 채팅 (모듈 11, F11-1): 같이 하기의 대기실과 게임 중에 200자까지, 한 사람이 초당 2개까지 보낸다.
 *
 * 검사와 기록과 알림을 한 방 락 안에서 한다. 그래서 같은 사람이 동시에 보내도 속도 제한이 지켜지고,
 * 방 전체가 받는 CHAT 순서가 버퍼 순서와 같다. 방 정리(F3-4)도 같은 락 안에서 닫힘 표시를 하므로,
 * 정리된 방에 버퍼가 다시 생기지 않는다.
 *
 * 거절은 ApiException으로 던진다. 보낸 사람에게 ERROR로 돌려주는 일은 WebSocket 진입점(게이트웨이)이 한다.
 * 채팅은 DB에 남기지 않는다.
 */
@Service
public class ChatService implements SnapshotPart, RoomCloseListener {

	/** 메시지 최대 길이 (F11-1). 한글 한 글자를 1자로 세도록 코드 포인트로 센다. */
	static final int MAX_TEXT_LENGTH = 200;
	static final String SNAPSHOT_KEY = "chat";

	private final RoomAccess roomRegistry;
	private final RoomBroadcaster roomBroadcaster;
	private final Clock clock;
	private final ConcurrentMap<String, ChatBuffer> buffersByRoomId = new ConcurrentHashMap<>();
	private final MeterRegistry registry;

	public ChatService(RoomAccess roomRegistry, RoomBroadcaster roomBroadcaster, Clock clock, MeterRegistry registry) {
		this.roomRegistry = roomRegistry;
		this.roomBroadcaster = roomBroadcaster;
		this.clock = clock;
		this.registry = registry;
		// 0으로 미리 등록해 둔다 — 안 그러면 첫 발생이 Prometheus increase()에 안 잡힌다(AI 리뷰 지적).
		registry.counter("notification.send.failed", "source", "room_notification");
	}

	/**
	 * 채팅을 보내고 방 전체에 CHAT을 알린다. 앞뒤 공백은 빼고 보낸다.
	 * 방이 없거나 정리됐으면 ROOM_NOT_FOUND, 참가자가 아니면 NOT_IN_ROOM,
	 * 혼자 하기·끝난 방이거나 text가 비었거나 200자를 넘으면 INVALID_REQUEST, 1초 안에 3번째면 CHAT_RATE_LIMITED.
	 * 잘못된 메시지는 전송 횟수에 세지 않는다.
	 */
	public ChatPayload send(Principal principal, String roomId, String text) {
		RoomAccess.View room = roomRegistry.findById(roomId)
				.orElseThrow(() -> new ApiException(ErrorCode.ROOM_NOT_FOUND));
		return room.withLock(() -> {
			if (room.isClosed()) {
				throw new ApiException(ErrorCode.ROOM_NOT_FOUND);
			}
			Seat seat = room.seatOf(principal)
					.orElseThrow(() -> new ApiException(ErrorCode.NOT_IN_ROOM));
			if (room.mode() != GameMode.MULTI) {
				throw new ApiException(ErrorCode.INVALID_REQUEST, "혼자 하기에서는 채팅을 할 수 없습니다.");
			}
			if (room.isFinished()) {
				throw new ApiException(ErrorCode.INVALID_REQUEST, "끝난 게임에서는 채팅을 할 수 없습니다.");
			}
			String stripped = validText(text);

			ChatBuffer buffer = buffersByRoomId.computeIfAbsent(roomId, id -> new ChatBuffer());
			Instant now = clock.instant();
			String senderKey = principal.identityKey();
			if (!buffer.canSend(senderKey, now)) {
				throw new ApiException(ErrorCode.CHAT_RATE_LIMITED);
			}
			ChatPayload message = new ChatPayload(seat.seat(), seat.nickname(), stripped, now.toEpochMilli());
			buffer.append(senderKey, message, now);
			notifyRoom(roomBroadcaster, roomId, ChatEvents.CHAT, message, registry);
			return message;
		});
	}

	@Override
	public String key() {
		return SNAPSHOT_KEY;
	}

	/** 그 방의 최근 50개를 오래된 순으로. 채팅이 없었던 방은 빈 목록. 모든 자리가 같은 것을 본다. */
	@Override
	public Object snapshotFor(String roomId, int seat) {
		return recentMessages(roomId);
	}

	List<ChatPayload> recentMessages(String roomId) {
		ChatBuffer buffer = buffersByRoomId.get(roomId);
		return buffer == null ? List.of() : buffer.recent();
	}

	/** 방이 정리되면 그 방의 채팅을 지운다. RoomLifecycle가 방 락 안에서 부른다. */
	@Override
	public void onRoomClosed(RoomContext room) {
		buffersByRoomId.remove(room.roomId());
	}

	private static String validText(String text) {
		if (text == null) {
			throw new ApiException(ErrorCode.INVALID_REQUEST, "채팅 내용이 비어 있습니다.");
		}
		String stripped = text.strip();
		if (stripped.isEmpty()) {
			throw new ApiException(ErrorCode.INVALID_REQUEST, "채팅 내용이 비어 있습니다.");
		}
		if (stripped.codePointCount(0, stripped.length()) > MAX_TEXT_LENGTH) {
			throw new ApiException(ErrorCode.INVALID_REQUEST, "채팅은 " + MAX_TEXT_LENGTH + "자까지 보낼 수 있습니다.");
		}
		return stripped;
	}
}
