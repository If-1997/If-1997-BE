package com.if1997.auth;

import java.util.stream.IntStream;

/** 단일 서버의 방 배정과 계정 변경을 직렬화한다. 두 회원을 통합할 때도 같은 순서로 잠근다. */
final class MemberLocks {
	private static final Object[] LOCKS = IntStream.range(0, 256).mapToObj(i -> new Object()).toArray();

	private MemberLocks() {}

	static int index(String id) {
		return Math.floorMod(id.hashCode(), LOCKS.length);
	}

	static Object at(int index) {
		return LOCKS[index];
	}

	static Object of(String id) {
		return at(index(id));
	}
}
