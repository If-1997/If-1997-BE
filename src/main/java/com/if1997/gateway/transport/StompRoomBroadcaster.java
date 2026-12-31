package com.if1997.gateway.transport;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.MeterRegistry;

import com.if1997.contract.event.RoomBroadcaster;
import com.if1997.contract.event.RoomSequence;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.room.RoomAccess;
import com.if1997.contract.room.RoomCloseListener;
import com.if1997.contract.room.RoomContext;
import com.if1997.gateway.dto.event.EventEnvelope;

/**
 * 모듈 2 게이트웨이의 진짜 RoomBroadcaster (F2-2). 이벤트에 번호(seq)를 붙여 STOMP로 보낸다.
 * - toRoom: /topic/rooms/{roomId}로 방 전체에. 번호는 방마다 1씩 늘어난다.
 * - toSeat: 그 자리 사람의 /user/queue/events로. 번호는 (방, 자리)마다 따로 센다.
 *
 * 번호를 정하는 일과 보내는 일을 방별 락 하나 안에서 한꺼번에 해서, 동시에 보내도 번호가 겹치거나 뒤바뀌지 않는다.
 * 보내기가 실패하면 번호를 올리지 않으므로, 실패한 이벤트 때문에 번호가 비지 않는다.
 * 이 락 안에서는 방 락(withLock)을 잡지 않는다. 방 락을 쥔 채 여기로 들어오는 경로(방 모듈의 알림)는 있어도,
 * 여기서 방 락을 기다리는 경로는 없어서 서로 맞물려 멈추지 않는다.
 *
 * 방이 정리되어도 번호는 바로 지우지 않는다. 방 모듈은 방을 정리한 뒤에 마지막 알림(ROOM_CLOSED, PLAYER_LEFT)을
 * 보내므로, 바로 지우면 그 알림의 번호가 1로 돌아가 클라이언트가 이미 본 번호로 보고 버린다.
 * 그래서 정리된 방의 번호는 잠시 두었다가, 다른 방이 정리될 때 오래된 것부터 지운다.
 */
@Component
public class StompRoomBroadcaster implements RoomBroadcaster, RoomSequence, RoomCloseListener {

	/** 정리된 방의 번호를 이만큼 두었다가 지운다. 정리 직후의 마지막 알림이 모두 나가기에 충분한 시간이다. */
	static final Duration CLOSED_STATE_RETENTION = Duration.ofMinutes(1);

	private static final Logger log = LoggerFactory.getLogger(StompRoomBroadcaster.class);

	private final SimpMessagingTemplate template;
	private final RoomAccess roomRegistry;
	private final Clock clock;
	private final ConcurrentMap<String, SequenceState> states = new ConcurrentHashMap<>();
	private final MeterRegistry registry;

	public StompRoomBroadcaster(SimpMessagingTemplate template, RoomAccess roomRegistry, Clock clock,
			MeterRegistry registry) {
		this.template = template;
		this.roomRegistry = roomRegistry;
		this.clock = clock;
		this.registry = registry;
		// 0으로 미리 등록해 둔다 — 안 그러면 첫 발생이 Prometheus increase()에 안 잡힌다(AI 리뷰 지적).
		// 지금 toSeat에 실제로 쓰이는 type 값 2개를 직접 적는다(gateway 패키지라 도메인 상수를 import
		// 안 함 — 새 type이 추가되면 이 목록도 같이 늘려야 한다).
		for (String type : List.of("PORTFOLIO_UPDATED", "RUMOR_RECEIVED")) {
			registry.counter("stomp.seat_event.dropped", "type", type);
		}
	}

	@Override
	public void toRoom(String roomId, String type, Object payload) {
		SequenceState state = states.computeIfAbsent(roomId, id -> new SequenceState());
		synchronized (state) {
			long seq = state.roomSeq + 1;
			template.convertAndSend(GatewayDestinations.ROOM_TOPIC_PREFIX + roomId, envelope(type, roomId, seq, payload));
			state.roomSeq = seq;
		}
	}

	/** 방이나 자리를 찾지 못하면 보내지 않고 로그만 남긴다. 알림은 최선을 다해 보내는 것이기 때문이다. */
	@Override
	public void toSeat(String roomId, int seat, String type, Object payload) {
		Optional<String> userName = userNameOf(roomId, seat);
		if (userName.isEmpty()) {
			registry.counter("stomp.seat_event.dropped", "type", type).increment();
			log.warn("개인 이벤트를 받을 자리를 찾지 못했습니다: roomId={}, seat={}, type={}", roomId, seat, type);
			return;
		}
		SequenceState state = states.computeIfAbsent(roomId, id -> new SequenceState());
		synchronized (state) {
			long seq = state.seatSeqs.getOrDefault(seat, 0L) + 1;
			template.convertAndSendToUser(GatewayUser.destinationName(userName.get(), roomId),
					GatewayDestinations.USER_EVENTS_QUEUE, envelope(type, roomId, seq, payload));
			state.seatSeqs.put(seat, seq);
		}
	}

	@Override
	public long lastSeq(String roomId) {
		SequenceState state = states.get(roomId);
		if (state == null) {
			return 0;
		}
		synchronized (state) {
			return state.roomSeq;
		}
	}

	/** 정리된 방의 번호에 표시만 해 두고, 이미 오래전에 정리된 방의 번호를 지운다. */
	@Override
	public void onRoomClosed(RoomContext room) {
		// 정상 종료된 멀티는 GAME_FINISHED가 마지막 알림이다. 중단·퇴장은 닫은 뒤에도 알림이 남는다.
		if (room.mode() == GameMode.MULTI && room instanceof RoomAccess.View view && view.isFinished()) {
			states.remove(room.roomId());
			return;
		}
		Instant now = clock.instant();
		SequenceState state = states.get(room.roomId());
		if (state != null) {
			synchronized (state) {
				state.closedAt = now;
			}
		}
		purgeExpired(now);
	}

	private void purgeExpired(Instant now) {
		for (Map.Entry<String, SequenceState> entry : states.entrySet()) {
			SequenceState state = entry.getValue();
			boolean expired;
			synchronized (state) {
				expired = state.closedAt != null && state.closedAt.plus(CLOSED_STATE_RETENTION).isBefore(now);
			}
			if (expired) {
				states.remove(entry.getKey(), state);
			}
		}
	}

	private Optional<String> userNameOf(String roomId, int seat) {
		return roomRegistry.recipient(roomId, seat);
	}

	private EventEnvelope envelope(String type, String roomId, long seq, Object payload) {
		return new EventEnvelope(type, roomId, seq, clock.millis(), payload);
	}

	/** 방 하나의 번호들. 모든 접근은 이 객체의 락 안에서 한다. */
	private static final class SequenceState {
		long roomSeq;
		final Map<Integer, Long> seatSeqs = new HashMap<>();
		Instant closedAt;
	}
}
