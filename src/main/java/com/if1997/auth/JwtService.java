package com.if1997.auth;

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
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;

import com.if1997.common.error.ApiException;
import com.if1997.common.error.ErrorCode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;

/**
 * Principal을 JWT로 만들고 읽는다. 회원과 손님은 같은 모양의 토큰을 쓴다 (PRD "인증, 손님, 권한").
 * subject는 id, type과 nickname은 따로 담는다. 읽을 수 없는 토큰은 예외 대신 빈 값을 돌려준다.
 */
@Component
public class JwtService {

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

	public JwtService(JwtEncoder encoder, JwtDecoder decoder, AuthProperties properties, Clock clock) {
		this.encoder = encoder;
		this.decoder = decoder;
		this.clock = clock;
		this.ttl = properties.tokenTtl();
		this.secure = properties.cookieSecure();
		this.guestSlots = new Semaphore(properties.maxGuestSessions());
		this.memberSlots = new Semaphore(properties.maxMemberSessions());
	}

	public String issue(Principal principal) {
		return start(principal, false).getValue();
	}

	ResponseCookie start(Principal principal, boolean remember) {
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
			return cookie;
		} catch (RuntimeException e) {
			slots.release();
			throw e;
		}
	}

	Optional<ResponseCookie> renew(LoginSession session) {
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

	void logout(LoginSession session) {
		session.end(clock.instant(), true);
		release(session);
	}

	void renameMember(String id, String nickname) {
		sessions.values().stream().filter(s -> s.principal().type() == PrincipalType.USER
				&& s.principal().id().equals(id)).forEach(s -> s.rename(nickname));
	}

	void revokeOtherSessions(String id, LoginSession keep) {
		sessions.values().stream().filter(s -> s != keep && s.principal().type() == PrincipalType.USER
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
}
