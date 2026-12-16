package com.if1997.domain.auth.service;

import java.net.URI;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import com.if1997.contract.auth.SocialIdentityClient;
import com.if1997.contract.member.AccountChangePlan.Operation;
import com.if1997.contract.member.MemberAccountReader;
import com.if1997.contract.member.MemberAccountWriter;
import com.if1997.contract.member.MemberOperationGuard;
import com.if1997.contract.model.Principal;
import com.if1997.domain.auth.dto.request.AccountConfirmRequest;
import com.if1997.domain.auth.dto.response.AccountAuthorizationResponse;
import com.if1997.domain.auth.dto.response.AccountAuthorizationResponse.Preview;
import com.if1997.domain.auth.dto.response.MemberResponse;
import com.if1997.domain.auth.security.JwtService;
import com.if1997.domain.auth.security.LoginSession;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

@Service
public class AccountVerificationService {
	private final AuthService authentication;
	private final MemberAccountReader members;
	private final MemberAccountWriter writer;
	private final JwtService jwt;
	private final LoginFlows flows;
	private final SocialIdentityClient client;
	private final LoginRateLimiter limiter;
	private final MemberOperationGuard guard;

	public AccountVerificationService(AuthService authentication,
			MemberAccountReader members,
			MemberAccountWriter writer,
			JwtService jwt,
			LoginFlows flows,
			SocialIdentityClient client,
			LoginRateLimiter limiter, MemberOperationGuard guard) {
		this.guard = guard;
		this.authentication = authentication;
		this.members = members;
		this.writer = writer;
		this.jwt = jwt;
		this.flows = flows;
		this.client = client;
		this.limiter = limiter;
	}

	public ResponseEntity<AccountAuthorizationResponse> start(Authentication auth, HttpServletRequest http,
			String path, String action,
			String previous) {
		var session = authentication.member(auth);
		limiter.social(http.getRemoteAddr());
		var target = LoginFlows.provider(path);
		var intent = action.equals("link") ? Operation.LINK : Operation.UNLINK;
		var proof = new AccountProof(session.id(), target, intent, null);
		authentication.requireOutsideRoom(session.principal());
		var providers = members.account(Long.parseLong(session.principal().id())).providers();
		if (intent == Operation.UNLINK && providers.size() < 2) throw new ApiException(ErrorCode.LAST_PROVIDER);
		if (!providers.contains(proof.proofProvider()) || providers.contains(target) != (intent == Operation.UNLINK)) {
			throw new ApiException(ErrorCode.ACCOUNT_CONFLICT);
		}
		String state = UUID.randomUUID().toString();
		String nonce = UUID.randomUUID().toString();
		var url = client.authorize(proof.proofProvider(), state, nonce);
		var options = LoginFlows.Options.verify(proof.proofProvider(), proof);
		return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, flows.begin(options, previous, nonce, state))
				.body(new AccountAuthorizationResponse(url));
	}

	public Preview pending(Authentication auth,
			String browser) {
		return flows.pendingChange(browser, authentication.member(auth)).preview();
	}

	public ResponseEntity<MemberResponse> confirm(Authentication auth, AccountConfirmRequest request,
			String browser) {
		var session = authentication.member(auth);
		var plan = flows.pendingChange(browser, session).plan();
		String id = session.principal().id();
		String other = plan.source() == null ? id : plan.source().id();
		try (var ignored = guard.acquire(id, other)) {
			authentication.requireActive(session);
			writer.apply(session.principal(), plan, session.id(),
					() -> flows.confirm(browser, session, request.confirmation(), request.operation()));
			return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, flows.clearCookie())
					.body(MemberResponse.from(members.account(Long.parseLong(id))));
		}
	}

	ResponseEntity<Void> verifyAccount(LoginFlows.Options options, Authentication previous,
			String key, Principal owner) {
		var proof = options.proof();
		if (previous == null || !(previous.getDetails() instanceof LoginSession session)
				|| !jwt.active(session) || !session.id().equals(proof.sessionId())) {
			return AuthService.failure("ACCOUNT_VERIFICATION_FAILED");
		}
		if (proof.proofKey() == null) {
			if (owner == null || !owner.id().equals(session.principal().id())) {
				return AuthService.failure("ACCOUNT_VERIFICATION_FAILED");
			}
			String nonce = UUID.randomUUID().toString();
			String state = UUID.randomUUID().toString();
			URI next = client.authorize(proof.target(), state, nonce);
			String cookie = flows.begin(LoginFlows.Options.verify(proof.target(), proof.verified(key)), null, nonce, state);
			return ResponseEntity.status(HttpStatus.SEE_OTHER).location(next).header(HttpHeaders.SET_COOKIE, cookie).build();
		}
		var change = writer.prepare(proof.change(key), owner, session.principal());
		return ResponseEntity.status(HttpStatus.SEE_OTHER).location(URI.create("/enter?account=confirm"))
				.header(HttpHeaders.SET_COOKIE, flows.confirmation(options, change)).build();
	}
}
