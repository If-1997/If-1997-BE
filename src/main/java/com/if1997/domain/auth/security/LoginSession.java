package com.if1997.domain.auth.security;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.if1997.contract.model.Principal;

/** 한 번의 로그인으로 발급한 모든 JWT와 그 브라우저의 소켓이 공유하는 수명. */
public final class LoginSession {
	private final String id = UUID.randomUUID().toString();
	private volatile Principal principal;
	private final boolean persistent;
	private final Map<String, Runnable> onClose = new HashMap<>();
	private Instant expiresAt;
	private boolean ended;

	LoginSession(Principal principal, boolean persistent, Instant expiresAt) {
		this.principal = principal;
		this.persistent = persistent;
		this.expiresAt = expiresAt;
	}

	public Principal principal() {
		return principal;
	}

	void rename(String nickname) {
		principal = new Principal(principal.type(), principal.id(), nickname);
	}

	public String id() {
		return id;
	}

	boolean persistent() {
		return persistent;
	}

	public synchronized boolean active(Instant now) {
		return !ended && now.isBefore(expiresAt);
	}

	synchronized boolean extend(Instant now, Instant next) {
		if (!active(now)) {
			return false;
		}
		if (next.isAfter(expiresAt)) {
			expiresAt = next;
		}
		return true;
	}

	public synchronized boolean attach(String key, Runnable close, Instant now) {
		if (!active(now)) {
			return false;
		}
		onClose.put(key, close);
		return true;
	}

	public synchronized void detach(String key) {
		onClose.remove(key);
	}

	/** 만료 검사와 종료를 묶고, 네트워크 작업은 락을 풀고 나서 수행한다. */
	boolean end(Instant now, boolean force) {
		List<Runnable> callbacks;
		synchronized (this) {
			if (!force && active(now)) {
				return false;
			}
			ended = true;
			callbacks = List.copyOf(onClose.values());
			onClose.clear();
		}
		callbacks.forEach(Runnable::run);
		return true;
	}
}
