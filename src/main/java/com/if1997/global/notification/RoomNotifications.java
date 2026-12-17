package com.if1997.global.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.micrometer.core.instrument.MeterRegistry;

import com.if1997.contract.event.RoomBroadcaster;

/**
 * 방 전체 알림을 최선을 다해 보낸다. 방·게임·순위 모듈이 상태를 바꾼 뒤에 알릴 때 같이 쓴다.
 *
 * 전송이 실패해도 예외를 밖으로 내보내지 않고 로그만 남긴다. 방 상태가 기준이고 알림은 최선을 다해 보내는 것이라,
 * 이미 끝난 상태 변경을 실패로 만들지 않기 위해서다. 놓친 알림은 클라이언트가 seq 빈칸 감지(F2-2)나
 * 재접속 스냅샷(F12)으로 따라잡는다. 알림마다 따로 잡으므로, 앞의 알림이 실패해도 뒤의 알림은 보낸다.
 */
public final class RoomNotifications {

	private static final Logger log = LoggerFactory.getLogger(RoomNotifications.class);

	private RoomNotifications() {
	}

	public static void notifyRoom(RoomBroadcaster roomBroadcaster, String roomId, String type, Object payload,
			MeterRegistry registry) {
		try {
			roomBroadcaster.toRoom(roomId, type, payload);
		} catch (RuntimeException e) {
			registry.counter("notification.send.failed", "source", "room_notification").increment();
			log.warn("방 알림 전송 실패: roomId={}, type={}", roomId, type, e);
		}
	}
}
