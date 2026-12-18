package com.if1997.domain.auth.service;

import java.net.URI;
import java.util.Optional;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import com.if1997.contract.game.PlayerActivityView;
import com.if1997.contract.member.MemberAccountReader;
import com.if1997.contract.member.MemberAccountWriter;
import com.if1997.contract.member.MemberOperationGuard;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.auth.config.AuthProperties;
import com.if1997.domain.auth.dto.request.GuestLoginRequest;
import com.if1997.domain.auth.dto.request.NicknameChangeRequest;
import com.if1997.domain.auth.dto.response.MeResponse;
import com.if1997.domain.auth.dto.response.MemberResponse;
import com.if1997.domain.auth.dto.response.NicknameAvailabilityResponse;
import com.if1997.domain.auth.security.AuthCookie;
import com.if1997.domain.auth.security.JwtService;
import com.if1997.domain.auth.security.LoginSession;
import com.if1997.domain.auth.security.SecurityContextPrincipalProvider;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

@Service
public class AuthService {
	private final JwtService jwtService;
	private final AuthProperties properties;
	private final SecurityContextPrincipalProvider principalProvider;
	private final PlayerActivityView activity;
	private final LoginRateLimiter limiter;
	private final LoginFlows flows;
	private final MemberAccountReader members;
	private final MemberAccountWriter writer;
	private final MemberOperationGuard guard;

	public AuthService(JwtService jwtService,
			AuthProperties properties,
			SecurityContextPrincipalProvider principalProvider,
			PlayerActivityView activity,
			LoginRateLimiter limiter,
			LoginFlows flows,
			MemberAccountReader members,
			MemberAccountWriter writer,
			MemberOperationGuard guard) {
		this.jwtService = jwtService;
		this.properties = properties;
		this.principalProvider = principalProvider;
		this.activity = activity;
		this.limiter = limiter;
		this.flows = flows;
		this.members = members;
		this.writer = writer;
		this.guard = guard;
	}

	public static final String FLOW_COOKIE = LoginFlows.COOKIE;

	public ResponseEntity<MeResponse> startAsGuest(GuestLoginRequest request,
			HttpServletRequest http) {
		Optional<Principal> existing = principalProvider.find();
		if (existing.isPresent()) {
			return ResponseEntity.ok(meOf(existing.get()));
		}
		limiter.guest(http.getRemoteAddr());
		Principal guest = new Principal(PrincipalType.GUEST, UUID.randomUUID().toString(),
				members.validNickname(request == null ? null : request.nickname()));
		ResponseCookie cookie = jwtService.start(guest, false).cookie();
		return ResponseEntity.ok()
				.header(HttpHeaders.SET_COOKIE, cookie.toString())
				.body(meOf(guest));
	}

	public ResponseEntity<Void> logout(Authentication authentication,
			String flow) {
		flows.cancel(flow);
		jwtService.logout((LoginSession) authentication.getDetails());
		ResponseCookie cookie = AuthCookie.expire(properties.cookieSecure());
		return ResponseEntity.noContent()
				.header(HttpHeaders.SET_COOKIE, cookie.toString(), flows.clearCookie())
				.build();
	}

	public MeResponse me() {
		return meOf(principalProvider.current());
	}

	private MeResponse meOf(Principal principal) {
		return MeResponse.from(principal, activity.current(principal, GameMode.SINGLE).orElse(null),
				activity.current(principal, GameMode.MULTI).orElse(null));
	}

	public NicknameAvailabilityResponse available(HttpServletRequest http,
			String nickname) {
		limiter.nickname(http.getRemoteAddr());
		return new NicknameAvailabilityResponse(members.available(nickname));
	}

	public MemberResponse account(Authentication auth) {
		return MemberResponse.from(members.account(Long.parseLong(member(auth).principal().id())));
	}

	public ResponseEntity<MemberResponse> rename(Authentication auth, NicknameChangeRequest request) {
		var session = member(auth);
		String id = session.principal().id();
		try (var ignored = guard.acquire(id)) {
			requireActive(session);
			var result = writer.rename(Long.parseLong(id), request.nickname());
			var account = MemberResponse.from(result.account());
			if (!result.changed()) return ResponseEntity.ok(account);
			var response = ResponseEntity.ok();
			jwtService.renew(session).ifPresent(cookie -> response.header(HttpHeaders.SET_COOKIE, cookie.toString()));
			return response.body(account);
		}
	}

	LoginSession member(Authentication auth) {
		if (auth == null || !(auth.getDetails() instanceof LoginSession session)) {
			throw new ApiException(ErrorCode.UNAUTHENTICATED);
		}
		requireActive(session);
		if (session.principal().type() != PrincipalType.USER) throw new ApiException(ErrorCode.LOGIN_REQUIRED);
		return session;
	}

	void requireActive(LoginSession session) {
		if (!jwtService.active(session)) throw new ApiException(ErrorCode.UNAUTHENTICATED);
	}

	void requireOutsideRoom(Principal member) {
		if (activity.hasAssignment(member)) throw new ApiException(ErrorCode.ACCOUNT_IN_ROOM);
	}

	static ResponseEntity<Void> failure(String reason) {
		// 인증 코드, 외부 오류 원문, 사용자 입력은 리다이렉트 주소에 싣지 않는다.
		return ResponseEntity.status(HttpStatus.SEE_OTHER)
				.location(URI.create("/enter?loginError=" + reason)).build();
	}
}
