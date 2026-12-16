package com.if1997.contract.room;

import java.time.Instant;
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

	/**
	 * 플레이어 입력(주문, 준비 완료)을 처리했다고 남긴다. withLock 안에서 부른다.
	 * 혼자 하기는 사고팔기에 시간 제한이 없어, 마지막 입력 뒤 24시간이 지나면 방을 정리한다 (F3-4).
	 * 입력을 받는 모듈이 이것을 부르지 않으면 플레이 중인 혼자 하기 방도 24시간 뒤에 정리된다.
	 */
	void recordActivity(Instant now);
}
