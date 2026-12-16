package com.if1997.domain.member.lock;

import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.IntStream;

import org.springframework.stereotype.Component;

import com.if1997.contract.member.MemberOperationGuard;

@Component
final class MemberLocks implements MemberOperationGuard {
	private final ReentrantLock[] locks = IntStream.range(0, 256)
			.mapToObj(i -> new ReentrantLock()).toArray(ReentrantLock[]::new);

	int index(String id) {
		return Math.floorMod(id.hashCode(), locks.length);
	}

	@Override
	public Lease acquire(String member, String other) {
		int a = index(member);
		int b = index(other);
		var first = locks[Math.min(a, b)];
		var last = locks[Math.max(a, b)];
		first.lock();
		if (first != last) last.lock();
		return () -> {
			if (first != last) last.unlock();
			first.unlock();
		};
	}
}
