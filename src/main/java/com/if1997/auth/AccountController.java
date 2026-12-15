package com.if1997.auth;

import java.net.URI;
import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.if1997.auth.AccountChange.Operation;
import com.if1997.common.error.ApiException;
import com.if1997.common.error.ErrorCode;
import com.if1997.contract.PendingGameResults;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.room.RoomRegistry;

import jakarta.servlet.http.HttpServletRequest;

@RestController
@RequestMapping("/api")
class AccountController {
	private final SocialMembers members;
	private final JwtService jwt;
	private final RoomRegistry rooms;
	private final LoginFlows flows;
	private final SocialLoginClient client;
	private final LoginRateLimiter limiter;
	private final PendingGameResults results;

	AccountController(SocialMembers members, JwtService jwt, RoomRegistry rooms, LoginFlows flows,
			SocialLoginClient client, LoginRateLimiter limiter, PendingGameResults results) {
		this.members = members;
		this.jwt = jwt;
		this.rooms = rooms;
		this.flows = flows;
		this.client = client;
		this.limiter = limiter;
		this.results = results;
	}

	record Availability(boolean available) {}
	record Rename(String nickname) {}
	record Authorization(URI authorizationUrl) {}
	record Confirmation(String confirmation, Operation operation) {}

	@GetMapping("/auth/nickname")
	Availability available(HttpServletRequest http,
			@RequestParam(name = "nickname", required = false) String nickname) {
		limiter.nickname(http.getRemoteAddr());
		return new Availability(members.available(nickname));
	}

	@GetMapping("/me/account")
	SocialMembers.Account account(Authentication auth) {
		return members.account(Long.parseLong(member(auth).principal().id()));
	}

	@PatchMapping("/me/nickname")
	ResponseEntity<SocialMembers.Account> rename(Authentication auth, @RequestBody Rename request) {
		var session = member(auth);
		String id = session.principal().id();
		synchronized (MemberLocks.of(id)) {
			requireActive(session);
			requireOutsideRoom(session.principal());
			var result = members.rename(Long.parseLong(id), request.nickname());
			var account = result.account();
			if (!result.changed()) return ResponseEntity.ok(account);
			jwt.renameMember(id, account.nickname());
			var response = ResponseEntity.ok();
			jwt.renew(session).ifPresent(cookie -> response.header(HttpHeaders.SET_COOKIE, cookie.toString()));
			return response.body(account);
		}
	}

	/** 현재 계정의 남길 수단부터 확인한다. 대상 공급자 인증은 두 번째 콜백에서 완료된다. */
	@PostMapping(path = "/auth/{provider:google|naver}/{action:link|unlink}", consumes = MediaType.APPLICATION_JSON_VALUE)
	ResponseEntity<Authorization> start(Authentication auth, HttpServletRequest http,
			@PathVariable("provider") String path, @PathVariable("action") String action,
			@CookieValue(name = LoginFlows.COOKIE, required = false) String previous) {
		var session = member(auth);
		limiter.social(http.getRemoteAddr());
		var target = LoginProvider.fromPath(path);
		var intent = action.equals("link") ? Operation.LINK : Operation.UNLINK;
		var proof = new AccountChange.Proof(session.id(), target, intent, null);
		requireOutsideRoom(session.principal());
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
				.body(new Authorization(url));
	}

	@GetMapping("/auth/account/pending")
	AccountChange.Preview pending(Authentication auth,
			@CookieValue(name = LoginFlows.COOKIE, required = false) String browser) {
		return flows.pendingChange(browser, member(auth)).preview();
	}

	@PostMapping(path = "/auth/account/confirm", consumes = MediaType.APPLICATION_JSON_VALUE)
	ResponseEntity<SocialMembers.Account> confirm(Authentication auth, @RequestBody Confirmation request,
			@CookieValue(name = LoginFlows.COOKIE, required = false) String browser) {
		var session = member(auth);
		var change = flows.pendingChange(browser, session);
		String id = session.principal().id();
		int first = MemberLocks.index(id);
		int second = change.source() == null ? first : MemberLocks.index(change.source().id());
		synchronized (MemberLocks.at(Math.min(first, second))) {
			synchronized (MemberLocks.at(Math.max(first, second))) {
				requireActive(session);
				requireOutsideRoom(session.principal());
				if (change.operation() == Operation.MERGE) {
					requireOutsideRoom(change.source());
					if (results.hasPending(id) || results.hasPending(change.source().id())) {
						throw new ApiException(ErrorCode.ACCOUNT_RESULT_PENDING);
					}
				}
				flows.confirm(browser, session, request.confirmation(), request.operation());
				members.apply(Long.parseLong(id), change);
				if (change.operation() == Operation.MERGE) jwt.revokeOtherSessions(change.source().id(), null);
				jwt.revokeOtherSessions(id, session);
				return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, flows.clearCookie())
						.body(members.account(Long.parseLong(id)));
			}
		}
	}

	private LoginSession member(Authentication auth) {
		if (auth == null || !(auth.getDetails() instanceof LoginSession session)) {
			throw new ApiException(ErrorCode.UNAUTHENTICATED);
		}
		requireActive(session);
		if (session.principal().type() != PrincipalType.USER) throw new ApiException(ErrorCode.LOGIN_REQUIRED);
		return session;
	}

	private void requireActive(LoginSession session) {
		if (!jwt.active(session)) throw new ApiException(ErrorCode.UNAUTHENTICATED);
	}

	private void requireOutsideRoom(Principal member) {
		if (rooms.roomIdOfMember(member.identityKey()).isPresent()) throw new ApiException(ErrorCode.ACCOUNT_IN_ROOM);
	}
}
