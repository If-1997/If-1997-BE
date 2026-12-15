package com.if1997.auth;

import java.net.URI;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.if1997.common.error.ApiException;
import com.if1997.common.error.ErrorCode;
import com.if1997.contract.model.Principal;

import jakarta.servlet.http.HttpServletRequest;

@RestController
@RequestMapping("/api/auth/{provider:naver|google}")
public class SocialLoginController {
	private final SocialLoginClient client;
	private final SocialMembers members;
	private final JwtService jwt;
	private final LoginFlows flows;
	private final LoginRateLimiter limiter;

	SocialLoginController(SocialLoginClient client, SocialMembers members, JwtService jwt,
			LoginFlows flows, LoginRateLimiter limiter) {
		this.client = client;
		this.members = members;
		this.jwt = jwt;
		this.flows = flows;
		this.limiter = limiter;
	}

	@GetMapping("/login")
	public ResponseEntity<Void> login(@PathVariable("provider") String path,
			HttpServletRequest http,
			@RequestParam(name = "remember", defaultValue = "false") boolean remember,
			@RequestParam(name = "returnTo", defaultValue = "/enter") String returnTo,
			@CookieValue(name = LoginFlows.COOKIE, required = false) String previousFlow) {
		if (!returnTo.matches("/enter|/solo|/join/[A-Z2-9]{6}")) {
			return failure("INVALID_RETURN");
		}
		limiter.social(http.getRemoteAddr());
		LoginProvider provider = LoginProvider.fromPath(path);
		String state = UUID.randomUUID().toString();
		String nonce = UUID.randomUUID().toString();
		URI url = client.authorize(provider, state, nonce);
		String cookie = flows.begin(new LoginFlows.Options(provider, remember, returnTo), previousFlow, nonce, state);
		return ResponseEntity.status(HttpStatus.FOUND).location(url)
				.header(HttpHeaders.SET_COOKIE, cookie).build();
	}

	@GetMapping("/callback")
	public ResponseEntity<Void> callback(@PathVariable("provider") String path,
			@RequestParam(name = "code", required = false) String code,
			@RequestParam(name = "state", required = false) String state,
			@CookieValue(name = LoginFlows.COOKIE, required = false) String browser, Authentication previous) {
		LoginProvider provider = LoginProvider.fromPath(path);
		var pending = flows.claimCallback(browser, provider, state);
		if (pending == null) {
			return failure("INVALID_STATE");
		}
		if (code == null || code.isBlank()) {
			flows.cancel(browser);
			return failure("LOGIN_CANCELLED");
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
			return failure("INVALID_STATE");
		}
		if (pending.options().proof() != null) {
			return verifyAccount(pending.options(), previous, key, existing.orElse(null));
		}
		if (existing.isPresent()) {
			return complete(existing.get(), pending.options(), previous, key);
		}
		// 최초 가입만 닉네임을 받는다. 공급자 식별자는 서버에만 두고 브라우저 쿠키를 교체한다.
		String signup = flows.signup(pending.options(), key);
		return ResponseEntity.status(HttpStatus.SEE_OTHER).location(URI.create("/enter?signup=" + path))
				.header(HttpHeaders.SET_COOKIE, signup).build();
	}

	private ResponseEntity<Void> verifyAccount(LoginFlows.Options options, Authentication previous,
			String key, Principal owner) {
		var proof = options.proof();
		if (previous == null || !(previous.getDetails() instanceof LoginSession session)
				|| !jwt.active(session) || !session.id().equals(proof.sessionId())) {
			return failure("ACCOUNT_VERIFICATION_FAILED");
		}
		if (proof.proofKey() == null) {
			if (owner == null || !owner.id().equals(session.principal().id())) {
				return failure("ACCOUNT_VERIFICATION_FAILED");
			}
			String nonce = UUID.randomUUID().toString();
			String state = UUID.randomUUID().toString();
			URI next = client.authorize(proof.target(), state, nonce);
			String cookie = flows.begin(LoginFlows.Options.verify(proof.target(), proof.verified(key)), null, nonce, state);
			return ResponseEntity.status(HttpStatus.SEE_OTHER).location(next).header(HttpHeaders.SET_COOKIE, cookie).build();
		}
		var change = AccountChange.prepare(proof, key, owner, session.principal());
		return ResponseEntity.status(HttpStatus.SEE_OTHER).location(URI.create("/enter?account=confirm"))
				.header(HttpHeaders.SET_COOKIE, flows.confirmation(options, change)).build();
	}

	@PostMapping("/signup")
	public ResponseEntity<Void> signup(@PathVariable("provider") String path,
			@RequestParam(name = "nickname", required = false) String nickname,
			@CookieValue(name = LoginFlows.COOKIE, required = false) String browser, Authentication previous) {
		LoginProvider provider = LoginProvider.fromPath(path);
		String name;
		try {
			name = AuthController.validNickname(nickname);
		} catch (ApiException invalid) {
			return ResponseEntity.status(HttpStatus.SEE_OTHER)
					.location(URI.create("/enter?signup=" + path + "&loginError=NICKNAME_REQUIRED")).build();
		}
		var pending = flows.claimSignup(browser, provider);
		if (pending == null) {
			return failure("INVALID_STATE");
		}
		Principal member;
		try {
			member = members.findOrCreate(provider, pending.accountId(), name);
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
				: failure("INVALID_STATE");
	}

	private ResponseEntity<Void> complete(Principal member, LoginFlows.Options options, Authentication previous,
			String key) {
		ResponseCookie cookie;
		synchronized (MemberLocks.of(member.id())) {
			var current = members.find(options.provider(), key);
			if (current.isEmpty() || !current.get().id().equals(member.id())) return failure("ACCOUNT_CONFLICT");
			cookie = jwt.start(current.get(), options.remember());
		}
		if (previous != null && previous.getDetails() instanceof LoginSession old) {
			jwt.logout(old);
		}
		return ResponseEntity.status(HttpStatus.SEE_OTHER).location(URI.create(options.returnTo()))
				.header(HttpHeaders.SET_COOKIE, cookie.toString(), flows.clearCookie()).build();
	}

	@ExceptionHandler(ApiException.class)
	ResponseEntity<Void> apiError(ApiException exception) {
		return failure(exception.errorCode().name());
	}

	@ExceptionHandler(DataAccessException.class)
	ResponseEntity<Void> databaseError() {
		return failure("LOGIN_UNAVAILABLE");
	}

	private ResponseEntity<Void> failure(String reason) {
		// 인증 코드, 외부 오류 원문, 사용자 입력은 리다이렉트 주소에 싣지 않는다.
		return ResponseEntity.status(HttpStatus.SEE_OTHER)
				.location(URI.create("/enter?loginError=" + reason)).build();
	}
}
