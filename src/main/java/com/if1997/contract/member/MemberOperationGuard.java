package com.if1997.contract.member;

/** 회원 번호를 기준으로 방 배정과 계정 변경을 직렬화한다. */
public interface MemberOperationGuard {
	interface Lease extends AutoCloseable {
		@Override
		void close();
	}

	default Lease acquire(String member) {
		return acquire(member, member);
	}

	Lease acquire(String member, String other);
}
