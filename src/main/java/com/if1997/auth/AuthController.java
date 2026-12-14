package com.if1997.auth;

import java.util.Optional;
import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.if1997.auth.dto.GuestLoginRequest;
import com.if1997.auth.dto.MeResponse;
import com.if1997.common.error.ApiException;
import com.if1997.common.error.ErrorCode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.room.RoomRegistry;

@RestController
@RequestMapping("/api")
public class AuthController {

	static final int NICKNAME_MIN_LENGTH = 2;
	static final int NICKNAME_MAX_LENGTH = 12;

	private final JwtService jwtService;
	private final AuthProperties properties;
	private final SecurityContextPrincipalProvider principalProvider;
	private final RoomRegistry roomRegistry;

	public AuthController(JwtService jwtService, AuthProperties properties,
			SecurityContextPrincipalProvider principalProvider, RoomRegistry roomRegistry) {
		this.jwtService = jwtService;
		this.properties = properties;
		this.principalProvider = principalProvider;
		this.roomRegistry = roomRegistry;
	}

	/**
	 * 닉네임만 받아 새 손님을 만들고 쿠키를 굽는다 (F1-1).
	 * 이미 로그인한 쿠키로 다시 부르면 새 손님을 만들지 않고 지금 사람을 그대로 돌려준다 (본문이 비어 있어도 된다).
	 * 로그인하지 않았는데 본문이 비어 있거나 nickname이 없으면 400이다.
	 * 새 손님이 되면 앉아 있던 방의 자리를 잃으므로, 닉네임을 바꾸려면 로그아웃부터 해야 한다.
	 */
	@PostMapping("/auth/guest")
	public ResponseEntity<MeResponse> startAsGuest(@RequestBody(required = false) GuestLoginRequest request) {
		Optional<Principal> existing = principalProvider.find();
		if (existing.isPresent()) {
			return ResponseEntity.ok(meOf(existing.get()));
		}
		Principal guest = new Principal(PrincipalType.GUEST, UUID.randomUUID().toString(),
				validNickname(request == null ? null : request.nickname()));
		ResponseCookie cookie = AuthCookie.issue(jwtService.issue(guest), properties.tokenTtl(),
				properties.cookieSecure());
		return ResponseEntity.ok()
				.header(HttpHeaders.SET_COOKIE, cookie.toString())
				.body(meOf(guest));
	}

	/** 쿠키를 지운다. 이미 낸 토큰을 서버에서 무효로 만들지는 않는다 (유효 기간 1일). */
	@PostMapping("/auth/logout")
	public ResponseEntity<Void> logout() {
		ResponseCookie cookie = AuthCookie.expire(properties.cookieSecure());
		return ResponseEntity.noContent()
				.header(HttpHeaders.SET_COOKIE, cookie.toString())
				.build();
	}

	@GetMapping("/me")
	public MeResponse me() {
		return meOf(principalProvider.current());
	}

	/** 로비 새로고침 복구(#67)용 roomId를 같이 담는다. 방이 없으면 null. */
	private MeResponse meOf(Principal principal) {
		String roomId = roomRegistry.roomIdOfMember(principal.identityKey()).orElse(null);
		return MeResponse.from(principal, roomId);
	}

	/** 앞뒤 공백을 뺀 닉네임이 2~12자이고 제어 문자가 없어야 한다 (PRD "인증, 손님, 권한"). */
	private static String validNickname(String nickname) {
		if (nickname == null) {
			throw invalidNickname();
		}
		String trimmed = nickname.strip();
		int length = trimmed.codePointCount(0, trimmed.length());
		if (length < NICKNAME_MIN_LENGTH || length > NICKNAME_MAX_LENGTH
				|| trimmed.codePoints().anyMatch(Character::isISOControl)) {
			throw invalidNickname();
		}
		return trimmed;
	}

	private static ApiException invalidNickname() {
		return new ApiException(ErrorCode.INVALID_REQUEST,
				"nickname은 " + NICKNAME_MIN_LENGTH + "~" + NICKNAME_MAX_LENGTH + "자여야 합니다.");
	}
}
