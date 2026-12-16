package com.if1997.domain.member.policy;

import java.text.Normalizer;
import java.util.Locale;

import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

public final class NicknamePolicy {
	private NicknamePolicy() {}

	private static final int NICKNAME_MIN_LENGTH = 2;
	private static final int NICKNAME_MAX_LENGTH = 12;

	public static String nameKey(String name) {
		return name.toLowerCase(Locale.ROOT);
	}

	public static String normalizeNickname(String nickname) {
		if (nickname == null) {
			throw invalidNickname();
		}
		return Normalizer.normalize(nickname.strip(), Normalizer.Form.NFC);
	}

	public static String validNickname(String nickname) {
		String normalized = normalizeNickname(nickname);
		validateNormalizedNickname(normalized);
		return normalized;
	}

	/** 한글 자모 입력 방식에 관계없이 NFC로 조합한 이름의 코드 포인트 수를 검사한다. */
	public static void validateNormalizedNickname(String normalized) {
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
