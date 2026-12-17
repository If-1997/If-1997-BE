package com.if1997.domain.game.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import org.springframework.context.ApplicationContext;

import io.micrometer.core.instrument.MeterRegistry;

import com.if1997.contract.event.RoomBroadcaster;
import com.if1997.contract.game.PhaseListener;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.domain.game.config.GameLoopProperties;
import com.if1997.domain.room.service.RoomRegistry;
import com.if1997.domain.room.service.RoomService;
import com.if1997.domain.room.service.RoomStatus;

/** 실제 방과 리스너로 마지막 턴까지 진행한다. 테스트에서 타이머와 결과 저장 시점만 제어한다. */
public final class QueuedResultGame {
	private QueuedResultGame() {}

	public static void runGame(ApplicationContext context, Principal host, Principal guest) {
		var rooms = context.getBean(RoomService.class);
		var clock = new MutableClock(Instant.now());
		var timer = new ManualGameTimer(clock);
		var service = new GameLoopService(context.getBean(RoomRegistry.class), rooms,
				context.getBean(GameRegistry.class), context.getBean(RoomBroadcaster.class),
				context.getBeanProvider(PhaseListener.class), timer, clock, context.getBean(GameLoopProperties.class),
				context.getBean(MeterRegistry.class));
		var room = rooms.createRoom(host, GameMode.MULTI, 4);
		rooms.joinByInviteCode(guest, room.inviteCode());
		GameLoopFixture.readyAll(room);
		service.start(host, room.roomId());
		timer.advance(Duration.ofHours(1));
		assertThat(room.status()).isEqualTo(RoomStatus.FINISHED);
	}
}
