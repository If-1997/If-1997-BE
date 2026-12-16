package com.if1997.domain.room.service;

/** 입장 결과. 같은 사람이 다시 들어와도 같은 값이 나온다. */
public record JoinResult(String roomId, int seat) {
}
