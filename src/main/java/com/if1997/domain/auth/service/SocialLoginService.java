package com.if1997.domain.auth.service;

import java.net.URI;
import java.util.Optional;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import com.if1997.contract.auth.LoginProvider;
import com.if1997.contract.auth.SocialIdentityClient;
import com.if1997.contract.member.MemberAccountReader;
import com.if1997.contract.member.MemberAccountWriter;
import com.if1997.contract.member.MemberOperationGuard;
import com.if1997.contract.model.Principal;
import com.if1997.domain.auth.security.JwtService;
import com.if1997.domain.auth.security.LoginSession;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

@Service
public class SocialLoginService {
	private final SocialIdentityClient client;
	private final MemberAccountReader members;
	private final MemberAccountWriter writer;
	private final JwtService jwt;
	private final LoginFlows flows;
	private final LoginRateLimiter limiter;
	private final AccountVerificationService verification;
	private final MemberOperationGuard guard;

	public SocialLoginService(SocialIdentityClient client,
			MemberAccountReader members,
			MemberAccountWriter writer,
			JwtService jwt,
			LoginFlows flows,
			LoginRateLimiter limiter,
			AccountVerificationService verification,
			MemberOperationGuard guard) {
		this.client = client;
		this.members = members;
		this.writer = writer;
		this.jwt = jwt;
		this.flows = flows;
		this.limiter = limiter;
		this.verification = verification;
		this.guard = guard;
	}

	public ResponseEntity<Void> login(String path,
			HttpServletRequest http,
			boolean remember,
			String returnTo,
			String previousFlow) {
		if (!returnTo.matches("/enter|/solo|/join/[A-Z2-9]{6}")) {
			return AuthService.failure("INVALID_RETURN");
		}
		limiter.social(http.getRemoteAddr());
		LoginProvider provider = LoginFlows.provider(path);
		String state = UUID.randomUUID().toString();
		String nonce = UUID.randomUUID().toString();
		URI url = client.authorize(provider, state, nonce);
		String cookie = flows.begin(new LoginFlows.Options(provider, remember, returnTo), previousFlow, nonce, state);
		return ResponseEntity.status(HttpStatus.FOUND).location(url)
				.header(HttpHeaders.SET_COOKIE, cookie).build();
	}

	public ResponseEntity<Void> callback(String path,
			String code,
			String state,
			String browser, Authentication previous) {
		LoginProvider provider = LoginFlows.provider(path);
		var pending = flows.claimCallback(browser, provider, state);
		if (pending == null) {
			return AuthService.failure("INVALID_STATE");
		}
		if (code == null || code.isBlank()) {
			flows.cancel(browser);
			return AuthService.failure("LOGIN_CANCELLED");
		}
		String key;
		Optional<Principal> existing;
		boolean valid;
		try {
			key = client.accountId(provider, code, pending.state(), pending.nonce());
			existing = members.find(provider, key);
		} finally {
			valid = flows.finish(browser);
		}
		if (!valid) {
			return AuthService.failure("INVALID_STATE");
		}
		if (pending.options().proof() != null) {
			return verification.verifyAccount(pending.options(), previous, key, existing.orElse(null));
		}
		if (existing.isPresent()) {
			return complete(existing.get(), pending.options(), previous, key);
		}
		// 최초 가입만 닉네임을 받는다. 공급자 식별자는 서버에만 두고 브라우저 쿠키를 교체한다.
		String signup = flows.signup(pending.options(), key);
		return ResponseEntity.status(HttpStatus.SEE_OTHER).location(URI.create("/enter?signup=" + path))
				.header(HttpHeaders.SET_COOKIE, signup).build();
	}

	public ResponseEntity<Void> signup(String path,
			String nickname,
			String browser, Authentication previous) {
		LoginProvider provider = LoginFlows.provider(path);
		String name;
		try {
			name = members.validNickname(nickname);
		} catch (ApiException invalid) {
			return ResponseEntity.status(HttpStatus.SEE_OTHER)
					.location(URI.create("/enter?signup=" + path + "&loginError=NICKNAME_REQUIRED")).build();
		}
		var pending = flows.claimSignup(browser, provider);
		if (pending == null) {
			return AuthService.failure("INVALID_STATE");
		}
		Principal member;
		try {
			member = writer.findOrCreate(provider, pending.accountId(), name);
		} catch (ApiException error) {
			if (error.errorCode() == ErrorCode.NICKNAME_TAKEN && flows.retrySignup(browser)) {
				return ResponseEntity.status(HttpStatus.SEE_OTHER)
						.location(URI.create("/enter?signup=" + path + "&loginError=NICKNAME_TAKEN")).build();
			}
			flows.finish(browser);
			throw error;
		} catch (RuntimeException error) {
			flows.finish(browser);
			throw error;
		}
		return flows.finish(browser) ? complete(member, pending.options(), previous, pending.accountId())
				: AuthService.failure("INVALID_STATE");
	}

	public ResponseEntity<Void> apiError(ApiException exception) {
		return AuthService.failure(exception.errorCode().name());
	}

	public ResponseEntity<Void> databaseError() {
		return AuthService.failure("LOGIN_UNAVAILABLE");
	}

	/**
	 * 로그인에 성공하면 같은 회원의 다른 세션(다른 기기·브라우저)은 모두 끊는다 — 싱글 세션 (이슈 #119).
	 * 끊기(revokeOtherSessions)는 guard.acquire 블록 안에서, 새 세션을 막 만든 직후 호출한다 — 밖에서 부르면
	 * 같은 회원이 거의 동시에 두 기기에서 로그인할 때 서로 방금 만든 세션을 지워 둘 다 로그아웃된 채로 끝날
	 * 수 있는 레이스가 생긴다. guard.acquire는 이미 AccountLinkService.apply가 같은 안에서 세션을 정리하는
	 * 선례가 있어 새로운 위험이 아니다. previous로 받은 세션(같은 브라우저, 예: 손님→회원 승격)은
	 * revokeOtherSessions가 타입 체크 때문에 못 건드리므로 원래대로 락 밖에서 따로 정리한다.
	 */
	private ResponseEntity<Void> complete(Principal member, LoginFlows.Options options, Authentication previous,
			String key) {
		JwtService.Started started;
		try (var ignored = guard.acquire(member.id())) {
			var current = members.find(options.provider(), key);
			if (current.isEmpty() || !current.get().id().equals(member.id())) return AuthService.failure("ACCOUNT_CONFLICT");
			started = jwt.start(current.get(), options.remember());
			jwt.revokeOtherSessions(member.id(), started.session().id());
		}
		if (previous != null && previous.getDetails() instanceof LoginSession old) {
			jwt.logout(old);
		}
		return ResponseEntity.status(HttpStatus.SEE_OTHER).location(URI.create(options.returnTo()))
				.header(HttpHeaders.SET_COOKIE, started.cookie().toString(), flows.clearCookie()).build();
	}
}
