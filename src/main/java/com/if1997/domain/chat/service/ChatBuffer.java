package com.if1997.domain.chat.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.if1997.domain.chat.dto.event.ChatPayload;

/**
 * 방 하나의 채팅 상태 (PRD "게임 중 메모리 상태"의 ChatBuffer): 최근 메시지와 보낸 사람별 최근 전송 시각.
 * 전송 시각은 자리 번호가 아니라 사람(Principal.identityKey)으로 센다. 대기실에서 나간 자리에 다른 사람이 앉으면
 * 자리 번호가 다시 쓰이므로, 자리로 세면 앞사람의 기록을 물려받거나 다시 들어온 사람이 제한을 피할 수 있다.
 * 쓰기는 ChatService가 방 락 안에서 하지만, 스냅샷 읽기는 방 락 없이 올 수 있어 메서드마다 이 객체로 동기화한다.
 * canSend와 append 사이의 원자성은 이 객체가 아니라 호출자의 방 락이 보장한다. 둘을 방 락 밖에서 따로 부르면 속도 제한이 깨진다.
 */
class ChatBuffer {

	/** 스냅샷에 담는 최근 메시지 수 (PRD "상태 스냅샷"). */
	static final int CAPACITY = 50;
	/** 한 사람이 RATE_WINDOW 안에 보낼 수 있는 메시지 수 (F11-1 "초당 2개"). */
	static final int RATE_LIMIT = 2;
	static final Duration RATE_WINDOW = Duration.ofSeconds(1);

	private final Deque<ChatPayload> messages = new ArrayDeque<>();
	private final Map<String, Deque<Instant>> sentTimesBySender = new HashMap<>();

	/**
	 * 이 사람이 지금 보내도 되는지. 최근 RATE_LIMIT개 중 가장 오래된 것이 RATE_WINDOW 안이면 안 된다 (슬라이딩 윈도).
	 * 정확히 RATE_WINDOW가 지난 시각에는 보낼 수 있다.
	 */
	synchronized boolean canSend(String senderKey, Instant now) {
		Deque<Instant> sentTimes = sentTimesBySender.get(senderKey);
		if (sentTimes == null || sentTimes.size() < RATE_LIMIT) {
			return true;
		}
		return !sentTimes.peekFirst().plus(RATE_WINDOW).isAfter(now);
	}

	/** 보낸 메시지를 남긴다. 가장 오래된 메시지와 전송 시각은 한도를 넘으면 버린다. */
	synchronized void append(String senderKey, ChatPayload message, Instant sentAt) {
		messages.addLast(message);
		if (messages.size() > CAPACITY) {
			messages.removeFirst();
		}
		Deque<Instant> sentTimes = sentTimesBySender.computeIfAbsent(senderKey, key -> new ArrayDeque<>());
		sentTimes.addLast(sentAt);
		if (sentTimes.size() > RATE_LIMIT) {
			sentTimes.removeFirst();
		}
	}

	/** 최근 메시지를 오래된 순으로 담은 복사본. */
	synchronized List<ChatPayload> recent() {
		return List.copyOf(messages);
	}
}
