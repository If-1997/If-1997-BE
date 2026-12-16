package com.if1997.domain.room.invite;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.random.RandomGenerator;

import org.junit.jupiter.api.Test;

class RandomInviteCodeGeneratorTest {

	@Test
	void 알파벳은_헷갈리는_문자_0_O_1_I_L을_뺀_31자다() {
		assertThat(RandomInviteCodeGenerator.ALPHABET)
				.hasSize(31)
				.doesNotContain("0", "O", "1", "I", "L");
	}

	@Test
	void 만든_코드는_항상_6자리이고_허용된_문자만_쓴다() {
		RandomInviteCodeGenerator generator = new RandomInviteCodeGenerator();

		for (int i = 0; i < 10_000; i++) {
			assertThat(generator.generate()).matches("[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{6}");
		}
	}

	@Test
	void 주입한_난수로_문자를_고른다() {
		RandomGenerator alwaysZero = () -> 0L;

		String code = new RandomInviteCodeGenerator(alwaysZero).generate();

		assertThat(code).isEqualTo("AAAAAA");
	}
}
