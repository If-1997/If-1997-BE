package com.if1997.auth;

import java.text.Normalizer;
import java.util.Optional;
import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;

import com.if1997.auth.dto.GuestLoginRequest;
import com.if1997.auth.dto.MeResponse;
import com.if1997.common.error.ApiException;
import com.if1997.common.error.ErrorCode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.game.GameRegistry;
import com.if1997.room.RoomRegistry;
import com.if1997.room.RoomStatus;

@RestController
@RequestMapping("/api")
public class AuthController {

	static final int NICKNAME_MIN_LENGTH = 2;
	static final int NICKNAME_MAX_LENGTH = 12;

	private final JwtService jwtService;
	private final AuthProperties properties;
	private final SecurityContextPrincipalProvider principalProvider;
	private final RoomRegistry roomRegistry;
	private final GameRegistry gameRegistry;
	private final LoginRateLimiter limiter;
	private final LoginFlows flows;

	public AuthController(JwtService jwtService, AuthProperties properties,
			SecurityContextPrincipalProvider principalProvider, RoomRegistry roomRegistry,
			GameRegistry gameRegistry, LoginRateLimiter limiter, LoginFlows flows) {
		this.limiter = limiter;
		this.flows = flows;
		this.jwtService = jwtService;
		this.properties = properties;
		this.principalProvider = principalProvider;
		this.roomRegistry = roomRegistry;
		this.gameRegistry = gameRegistry;
	}

	/**
	 * 닉네임만 받아 새 손님을 만들고 쿠키를 굽는다 (F1-1).
	 * 이미 로그인한 쿠키로 다시 부르면 새 손님을 만들지 않고 지금 사람을 그대로 돌려준다 (본문이 비어 있어도 된다).
	 * 로그인하지 않았는데 본문이 비어 있거나 nickname이 없으면 400이다.
	 * 새 손님이 되면 앉아 있던 방의 자리를 잃으므로, 닉네임을 바꾸려면 로그아웃부터 해야 한다.
	 */
	@PostMapping("/auth/guest")
	public ResponseEntity<MeResponse> startAsGuest(@RequestBody(required = false) GuestLoginRequest request,
			HttpServletRequest http) {
		Optional<Principal> existing = principalProvider.find();
		if (existing.isPresent()) {
			return ResponseEntity.ok(meOf(existing.get()));
		}
		limiter.guest(http.getRemoteAddr());
		Principal guest = new Principal(PrincipalType.GUEST, UUID.randomUUID().toString(),
				validNickname(request == null ? null : request.nickname()));
		ResponseCookie cookie = jwtService.start(guest, false);
		return ResponseEntity.ok()
				.header(HttpHeaders.SET_COOKIE, cookie.toString())
				.body(meOf(guest));
	}

	/** 로그인 세션과 소켓을 종료하고 쿠키를 지운다. 진행 중인 방은 별도로 유지한다. */
	@PostMapping("/auth/logout")
	public ResponseEntity<Void> logout(Authentication authentication,
			@CookieValue(name = LoginFlows.COOKIE, required = false) String flow) {
		flows.cancel(flow);
		jwtService.logout((LoginSession) authentication.getDetails());
		ResponseCookie cookie = AuthCookie.expire(properties.cookieSecure());
		return ResponseEntity.noContent()
				.header(HttpHeaders.SET_COOKIE, cookie.toString(), flows.clearCookie())
				.build();
	}

	@GetMapping("/me")
	public MeResponse me() {
		return meOf(principalProvider.current());
	}

	/**
	 * 내 정보에 지금 들어가 있는 방을 붙인다. 방 상태와 게임 id를 방 락 안에서 함께 읽어,
	 * 게임이 시작되거나 방이 정리되는 순간과 겹쳐도 서로 어긋난 값(끝난 방의 gameId 등)을 돌려주지 않는다.
	 * 방 배정을 읽은 뒤 락을 잡기 전에 방이 정리됐으면 방이 없는 것으로 본다.
	 */
	private MeResponse meOf(Principal principal) {
		return roomRegistry.roomIdOfMember(principal.identityKey())
				.flatMap(roomRegistry::findById)
				.map(room -> room.withLock(() -> {
					if (room.isClosed() || room.seatOf(principal).isEmpty()) {
						return MeResponse.from(principal);
					}
					String gameId = room.status() == RoomStatus.PLAYING
							? gameRegistry.gameIdOfRoom(room.roomId()).orElse(null)
							: null;
					return MeResponse.inRoom(principal, room.roomId(), gameId, room.mode());
				}))
				.orElseGet(() -> MeResponse.from(principal));
	}

	static String normalizeNickname(String nickname) {
		if (nickname == null) {
			throw invalidNickname();
		}
		return Normalizer.normalize(nickname.strip(), Normalizer.Form.NFC);
	}

	static String validNickname(String nickname) {
		String normalized = normalizeNickname(nickname);
		validateNormalizedNickname(normalized);
		return normalized;
	}

	/** 한글 자모 입력 방식에 관계없이 NFC로 조합한 이름의 코드 포인트 수를 검사한다. */
	static void validateNormalizedNickname(String normalized) {
		int length = normalized.codePointCount(0, normalized.length());
		if (length < NICKNAME_MIN_LENGTH || length > NICKNAME_MAX_LENGTH
				|| normalized.codePoints().anyMatch(Character::isISOControl)) {
			throw invalidNickname();
		}
	}

	private static ApiException invalidNickname() {
		return new ApiException(ErrorCode.INVALID_REQUEST,
				"nickname은 " + NICKNAME_MIN_LENGTH + "~" + NICKNAME_MAX_LENGTH + "자여야 합니다.");
	}
}
