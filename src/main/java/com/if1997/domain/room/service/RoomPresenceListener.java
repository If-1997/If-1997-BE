package com.if1997.domain.room.service;

import static com.if1997.global.notification.RoomNotifications.notifyRoom;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.MeterRegistry;

import com.if1997.contract.event.RoomBroadcaster;
import com.if1997.contract.event.SessionPresenceListener;
import com.if1997.contract.event.SessionPresenceOrder;
import com.if1997.contract.model.Principal;
import com.if1997.domain.room.dto.event.PlayerConnectionPayload;

/**
 * 세션이 끊기고 다시 붙는 것을 Seat.connected에 반영한다 (F12-2).
 * SessionPresenceTracker가 방과 사람별로 한 번씩만 불러줘서(같은 사람의 다른 탭이 남아 있으면
 * 다시 안 불림), 이 클래스는 Seat.connected를 바꾸는 유일한 production 코드다.
 * 게임 루프(4)가 바뀐 connected 값으로 "준비 완료" 재판단을 하므로, @Order로 먼저 불리게 한다.
 */
@Component
@Order(SessionPresenceOrder.ROOM)
public class RoomPresenceListener implements SessionPresenceListener {

	private final RoomRegistry roomRegistry;
	private final RoomBroadcaster roomBroadcaster;
	private final MeterRegistry registry;

	public RoomPresenceListener(RoomRegistry roomRegistry, RoomBroadcaster roomBroadcaster, MeterRegistry registry) {
		this.roomRegistry = roomRegistry;
		this.roomBroadcaster = roomBroadcaster;
		this.registry = registry;
		// 0으로 미리 등록해 둔다 — 안 그러면 첫 발생이 Prometheus increase()에 안 잡힌다(AI 리뷰 지적).
		registry.counter("notification.send.failed", "source", "room_notification");
	}

	@Override
	public void onConnected(Principal principal, String roomId) {
		markSeat(principal, roomId, true);
	}

	@Override
	public void onDisconnected(Principal principal, String roomId) {
		markSeat(principal, roomId, false);
	}

	/**
	 * 그 사람이 있는 방을 찾아 자리의 connected를 바꾸고 PLAYER_CONNECTION을 보낸다. 어느 방에도
	 * 없거나, 그 사이 방이 닫혔거나, 이미 같은 값이면 조용히 무시한다. 확인과 변경을 방 락 안에서
	 * 한 번에 묶어 closeRoom과 순서가 어긋나지 않게 한다 (#67에서 고친 것과 같은 이유).
	 */
	private void markSeat(Principal principal, String roomId, boolean connected) {
		if (roomId == null) return;
		roomRegistry.findById(roomId)
				.ifPresent(room -> room.withLock(() -> {
					if (room.isClosed() || room.isFinished()) {
						return null;
					}
					room.seatOf(principal)
							.filter(seat -> seat.connected() != connected)
							.ifPresent(seat -> {
								seat.markConnected(connected);
								notifyRoom(roomBroadcaster, room.roomId(), RoomEvents.PLAYER_CONNECTION,
										PlayerConnectionPayload.from(seat), registry);
							});
					return null;
				}));
	}
}
