package com.if1997.contract;

import java.util.List;
import java.util.function.Supplier;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Seat;

/** 모듈 3 방·대기실이 만든다. 같은 방의 상태 변경은 모두 withLock 안에서 한다. */
public interface RoomContext {

	String roomId();

	GameMode mode();

	List<Seat> seats();

	<T> T withLock(Supplier<T> action);
}
