package com.if1997.domain.game.dto.event;

import java.util.List;

/** READY_UPDATED의 payload. 자리 번호 오름차순. */
public record ReadyUpdatedPayload(List<Integer> readySeats) {
}
