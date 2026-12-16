package com.if1997.domain.member.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.text.Normalizer;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.if1997.global.exception.ApiException;

class NicknamePolicyTest {
	@Test
	@DisplayName("한글은 NFC 조합 후 2자와 12자 경계를 검사하고 영문 키의 대소문자를 통일한다")
	void checksNormalizedCodePoints() {
		for (int length : new int[]{2, 12}) {
			String name = "가".repeat(length);
			assertThat(NicknamePolicy.validNickname(" " + Normalizer.normalize(name, Normalizer.Form.NFD) + " "))
					.isEqualTo(name);
		}
		for (int length : new int[]{1, 13}) {
			String value = Normalizer.normalize("가".repeat(length), Normalizer.Form.NFD);
			assertThatThrownBy(() -> NicknamePolicy.validNickname(value)).isInstanceOf(ApiException.class);
		}
		assertThat(NicknamePolicy.nameKey("A별")).isEqualTo(NicknamePolicy.nameKey("a별"));
	}
}
