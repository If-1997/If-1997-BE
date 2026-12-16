package com.if1997.domain.content;

import java.util.Objects;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import com.if1997.contract.model.Direction;

/**
 * RumorEvent(companyCode, direction, genuine)에 매칭되는 실제 문구.
 * genuine은 여기 없다 — 진위는 엔진이 정하고, 문구만으로는 진짜인지 알 수 없어야 한다 (S2).
 * JSON의 "_note"는 사람이 읽기 위한 주석용 필드다 — {@code ignoreUnknown}으로 무시하고 읽지 않는다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RumorTemplate(String id, String companyCode, Direction direction, String text) {

	public RumorTemplate {
		Objects.requireNonNull(id, "id는 필수입니다.");
		Objects.requireNonNull(companyCode, "companyCode는 필수입니다.");
		Objects.requireNonNull(direction, "direction은 필수입니다.");
		Objects.requireNonNull(text, "text는 필수입니다.");
		if (id.isBlank()) {
			throw new IllegalArgumentException("id는 빈 문자열일 수 없습니다.");
		}
		if (companyCode.isBlank()) {
			throw new IllegalArgumentException("companyCode는 빈 문자열일 수 없습니다.");
		}
		if (text.isBlank()) {
			throw new IllegalArgumentException("text는 빈 문자열일 수 없습니다.");
		}
	}
}
