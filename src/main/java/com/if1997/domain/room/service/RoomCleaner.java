package com.if1997.domain.room.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 방치되거나 종료 후 보관 기한이 지난 혼자 하기 방을 주기적으로 정리한다 (F3-4).
 * 혼자 하기는 사고팔기에 시간 제한이 없어, 정리하지 않으면 방이 메모리에 영원히 남는다.
 * 1분마다 훑으므로 실제 정리는 24시간에서 최대 1분쯤 늦을 수 있다.
 */
@Component
public class RoomCleaner {

	private static final Logger log = LoggerFactory.getLogger(RoomCleaner.class);

	static final long SWEEP_INTERVAL_MILLIS = 60_000;

	private final RoomService roomService;

	public RoomCleaner(RoomService roomService) {
		this.roomService = roomService;
	}

	@Scheduled(fixedDelay = SWEEP_INTERVAL_MILLIS, initialDelay = SWEEP_INTERVAL_MILLIS)
	public void closeExpiredRooms() {
		int closed = roomService.closeExpiredRooms();
		if (closed > 0) {
			log.info("만료된 방 {}개를 정리했습니다.", closed);
		}
	}
}
