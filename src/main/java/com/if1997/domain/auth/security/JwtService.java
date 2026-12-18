package com.if1997.domain.auth.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Semaphore;

import org.springframework.http.ResponseCookie;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;

import com.if1997.contract.auth.MemberSessionManager;
import com.if1997.contract.auth.SessionAccess;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.auth.config.AuthProperties;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

/**
 * Principal을 JWT로 만들고 읽는다. 회원과 손님은 같은 모양의 토큰을 쓴다 (PRD "인증, 손님, 권한").
 * subject는 id, type과 nickname은 따로 담는다. 읽을 수 없는 토큰은 예외 대신 빈 값을 돌려준다.
 */
@Component
public class JwtService implements SessionAccess, MemberSessionManager {

	static final String CLAIM_TYPE = "type";
	static final String CLAIM_NICKNAME = "nickname";

	private final JwtEncoder encoder;
	private final JwtDecoder decoder;
	private final Clock clock;
	private final Duration ttl;
	private final boolean secure;
	private final Semaphore guestSlots;
	private final Semaphore memberSlots;
	private final ConcurrentMap<String, LoginSession> sessions = new ConcurrentHashMap<>();
	private static final Duration MEMBER_IDLE = Duration.ofMinutes(30);

	public JwtService(JwtEncoder encoder, JwtDecoder decoder, AuthProperties properties, Clock clock,
			MeterRegistry registry) {
		this.encoder = encoder;
		this.decoder = decoder;
		this.clock = clock;
		this.ttl = properties.tokenTtl();
		this.secure = properties.cookieSecure();
		this.guestSlots = new Semaphore(properties.maxGuestSessions());
		this.memberSlots = new Semaphore(properties.maxMemberSessions());
		// 용량 상한에 가까워지는 걸 미리 보려는 게이지다(F15-2) — Semaphore라 스레드 안전하게 바로 읽힌다.
		registry.gauge("auth.session_slots.available", Tags.of("type", "guest"), guestSlots, Semaphore::availablePermits);
		registry.gauge("auth.session_slots.available", Tags.of("type", "member"), memberSlots, Semaphore::availablePermits);
	}

	/** 새로 만든 세션과 그 쿠키를 함께 돌려준다 — 호출부가 그 세션의 id로 다른 세션을 정리할 수 있게 한다(이슈 #119). */
	public record Started(LoginSession session, ResponseCookie cookie) {
	}

	public String issue(Principal principal) {
		return start(principal, false).cookie().getValue();
	}

	public Started start(Principal principal, boolean remember) {
		Instant now = clock.instant();
		boolean persistent = principal.type() == PrincipalType.GUEST || remember;
		Instant expires = now.plus(persistent ? ttl : MEMBER_IDLE);
		LoginSession session = new LoginSession(principal, persistent, expires);
		Semaphore slots = slotsFor(session);
		if (!slots.tryAcquire()) {
			throw new ApiException(ErrorCode.LOGIN_CAPACITY);
		}
		try {
			ResponseCookie cookie = sign(session, now, expires);
			sessions.put(session.id(), session);
			return new Started(session, cookie);
		} catch (RuntimeException e) {
			slots.release();
			throw e;
		}
	}

	public Optional<ResponseCookie> renew(LoginSession session) {
		Instant now = clock.instant();
		Instant expires = now.plus(session.persistent() ? ttl : MEMBER_IDLE);
		if (!session.extend(now, expires)) {
			return Optional.empty();
		}
		return Optional.of(sign(session, now, expires));
	}

	private ResponseCookie sign(LoginSession session, Instant now, Instant expires) {
		Principal principal = session.principal();
		JwtClaimsSet claims = JwtClaimsSet.builder()
				.subject(principal.id())
				.issuedAt(now)
				.expiresAt(expires)
				.claim("sid", session.id())
				.claim(CLAIM_TYPE, principal.type().name())
				.claim(CLAIM_NICKNAME, principal.nickname())
				.build();
		JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
		String token = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
		return session.persistent() ? AuthCookie.issue(token, ttl, secure) : AuthCookie.session(token, secure);
	}

	public Optional<Principal> parse(String token) {
		return authenticate(token).map(LoginSession::principal);
	}

	public Optional<LoginSession> authenticate(String token) {
		try {
			Jwt jwt = decoder.decode(token);
			Instant now = clock.instant();
			String id = jwt.getClaimAsString("sid");
			if (id == null || jwt.getExpiresAt() == null || !now.isBefore(jwt.getExpiresAt())) {
				return Optional.empty();
			}
			return Optional.ofNullable(sessions.get(id)).filter(s -> s.active(now)
					&& s.principal().id().equals(jwt.getSubject())
					&& s.principal().type().name().equals(jwt.getClaimAsString(CLAIM_TYPE)));
		} catch (JwtException | IllegalArgumentException e) {
			return Optional.empty();
		}
	}

	public boolean active(LoginSession session) {
		return session.active(clock.instant());
	}

	public boolean attach(LoginSession session, String socketId, Runnable close) {
		return session.attach(socketId, close, clock.instant());
	}

	public void logout(LoginSession session) {
		session.end(clock.instant(), true);
		release(session);
	}

	public void renameMember(String id, String nickname) {
		sessions.values().stream().filter(s -> s.principal().type() == PrincipalType.USER
				&& s.principal().id().equals(id)).forEach(s -> s.rename(nickname));
	}

	public void revokeOtherSessions(String id, String keepSessionId) {
		sessions.values().stream().filter(s -> !s.id().equals(keepSessionId) && s.principal().type() == PrincipalType.USER
				&& s.principal().id().equals(id)).forEach(this::logout);
	}

	private Semaphore slotsFor(LoginSession session) {
		return session.principal().type() == PrincipalType.GUEST ? guestSlots : memberSlots;
	}

	private void release(LoginSession session) {
		// 만료 정리와 로그아웃이 겹쳐도 실제로 제거한 요청만 한 자리를 돌려준다.
		if (sessions.remove(session.id(), session)) {
			slotsFor(session).release();
		}
	}

	@Scheduled(fixedDelay = 1000)
	void expireIdleSessions() {
		Instant now = clock.instant();
		sessions.forEach((id, session) -> {
			if (session.end(now, false)) {
				release(session);
			}
		});
	}

	@Override
	public String cookieName() {
		return AuthCookie.NAME;
	}

	@Override
	public Optional<Connection> verify(String token) {
		return authenticate(token).map(session -> new Connection(session.id(), session.principal()));
	}

	@Override
	public boolean active(Connection connection) {
		var session = sessions.get(connection.id());
		return session != null && active(session);
	}

	@Override
	public boolean attach(Connection connection, String socketId, Runnable close) {
		var session = sessions.get(connection.id());
		return session != null && attach(session, socketId, close);
	}

	@Override
	public void detach(Connection connection, String socketId) {
		var session = sessions.get(connection.id());
		if (session != null) session.detach(socketId);
	}
}
