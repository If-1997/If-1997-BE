package com.if1997.global.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.event.RoomBroadcaster;
import com.if1997.contract.fake.RecordingRoomBroadcaster;
import com.if1997.contract.fake.RecordingRoomBroadcaster.Sent;

class RoomNotificationsTest {

	/** toRoom이 항상 주어진 예외를 던지는 게이트웨이. */
	private static RoomBroadcaster throwing(RuntimeException toThrow) {
		return new RoomBroadcaster() {
			@Override
			public void toRoom(String roomId, String type, Object payload) {
				throw toThrow;
			}

			@Override
			public void toSeat(String roomId, int seat, String type, Object payload) {
				throw toThrow;
			}
		};
	}

	@Test
	void 방_전체에_그대로_보낸다() {
		RecordingRoomBroadcaster broadcaster = new RecordingRoomBroadcaster();

		RoomNotifications.notifyRoom(broadcaster, "room-1", "PLAYER_JOINED", "payload", new SimpleMeterRegistry());

		assertThat(broadcaster.sent()).containsExactly(new Sent("room-1", null, "PLAYER_JOINED", "payload"));
	}

	@Test
	void 전송이_실패해도_예외를_밖으로_내보내지_않는다() {
		RoomBroadcaster failing = throwing(new IllegalStateException("전송 실패"));

		assertThatCode(() -> RoomNotifications.notifyRoom(failing, "room-1", "PLAYER_JOINED", "payload",
				new SimpleMeterRegistry())).doesNotThrowAnyException();
	}

	@Test
	void 전송이_실패하면_지표로_남는다() {
		RoomBroadcaster failing = throwing(new IllegalStateException("전송 실패"));
		SimpleMeterRegistry registry = new SimpleMeterRegistry();

		RoomNotifications.notifyRoom(failing, "room-1", "PLAYER_JOINED", "payload", registry);

		assertThat(registry.get("notification.send.failed").tag("source", "room_notification").counter().count())
				.isEqualTo(1.0);
	}

	@Test
	void RuntimeException이_아닌_오류는_삼키지_않는다() {
		RoomBroadcaster broken = new RoomBroadcaster() {
			@Override
			public void toRoom(String roomId, String type, Object payload) {
				throw new AssertionError("Error는 그대로 올라가야 한다");
			}

			@Override
			public void toSeat(String roomId, int seat, String type, Object payload) {
			}
		};

		assertThatThrownBy(() -> RoomNotifications.notifyRoom(broken, "room-1", "PLAYER_JOINED", "payload",
				new SimpleMeterRegistry())).isInstanceOf(AssertionError.class);
	}
}
