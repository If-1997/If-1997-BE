package com.if1997.contract;

import java.util.List;
import java.util.function.Supplier;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Seat;

/**
 * 모듈 3 방·대기실이 만든다. 같은 방의 상태 변경은 모두 withLock 안에서 한다.
 * 읽은 값으로 판단해서 바꾸는 일(예: 지금 자리들로 게임 시작)은 읽기와 쓰기를 하나의 withLock으로 묶는다.
 */
public interface RoomContext {

	String roomId();

	GameMode mode();

	/** 지금 자리들의 복사본. 락 밖에서 불러도 안전하지만, 받은 뒤의 변경은 반영되지 않는다. */
	List<Seat> seats();

	<T> T withLock(Supplier<T> action);
}
