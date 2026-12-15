package com.if1997.auth;


import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.if1997.common.error.ApiException;
import com.if1997.common.error.ErrorCode;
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
	private final LoginRateLimiter limiter;

	AccountController(SocialMembers members, JwtService jwt, RoomRegistry rooms, LoginRateLimiter limiter) {
		this.members = members;
		this.jwt = jwt;
		this.rooms = rooms;
		this.limiter = limiter;
	}

	record Availability(boolean available) {}
	record Rename(String nickname) {}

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
			var account = members.rename(Long.parseLong(id), request.nickname());
			jwt.renameMember(id, account.nickname());
			var response = ResponseEntity.ok();
			jwt.renew(session).ifPresent(cookie -> response.header(HttpHeaders.SET_COOKIE, cookie.toString()));
			return response.body(account);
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
