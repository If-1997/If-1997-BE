package com.if1997.domain.room.invite;

import java.security.SecureRandom;
import java.util.random.RandomGenerator;

import org.springframework.stereotype.Component;

/**
 * 6자리 초대 코드. 영문 대문자와 숫자에서 헷갈리는 0, O, 1, I, L을 뺀 31자로 만든다 (F3-1).
 * 초대 코드는 게임 결과가 아니므로 게임 시드가 아닌 SecureRandom을 쓴다.
 */
@Component
public class RandomInviteCodeGenerator implements InviteCodeGenerator {

	static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
	static final int CODE_LENGTH = 6;

	private final RandomGenerator random;

	public RandomInviteCodeGenerator() {
		this(new SecureRandom());
	}

	RandomInviteCodeGenerator(RandomGenerator random) {
		this.random = random;
	}

	@Override
	public String generate() {
		StringBuilder code = new StringBuilder(CODE_LENGTH);
		for (int i = 0; i < CODE_LENGTH; i++) {
			code.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
		}
		return code.toString();
	}
}
