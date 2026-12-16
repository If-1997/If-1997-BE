package com.if1997.domain.content;

import java.util.Objects;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import com.if1997.contract.model.Direction;
import com.if1997.contract.model.NewsTarget;

/**
 * NewsEvent(target, targetId, direction, strength)에 매칭되는 실제 문구.
 * target이 MARKET이면 targetId는 null이어야 하고, SECTOR·COMPANY면 있어야 한다 — NewsEvent와 같은 규칙이다.
 * 실제 회사 코드·업종 값인지는 여기서 모른다 (ContentService가 CompanyCatalog/BoomSector로 교차 검증한다).
 * JSON의 "_note"는 사람이 읽기 위한 주석용 필드다 — {@code ignoreUnknown}으로 무시하고 읽지 않는다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record NewsTemplate(
		String id,
		NewsTarget target,
		String targetId,
		Direction direction,
		int strength,
		String headline,
		String body) {

	public NewsTemplate {
		Objects.requireNonNull(id, "id는 필수입니다.");
		Objects.requireNonNull(target, "target은 필수입니다.");
		Objects.requireNonNull(direction, "direction은 필수입니다.");
		Objects.requireNonNull(headline, "headline은 필수입니다.");
		Objects.requireNonNull(body, "body는 필수입니다.");
		if (id.isBlank()) {
			throw new IllegalArgumentException("id는 빈 문자열일 수 없습니다.");
		}
		if (headline.isBlank()) {
			throw new IllegalArgumentException("headline은 빈 문자열일 수 없습니다.");
		}
		if (body.isBlank()) {
			throw new IllegalArgumentException("body는 빈 문자열일 수 없습니다.");
		}
		if (strength < 1 || strength > 3) {
			throw new IllegalArgumentException("strength는 1~3이어야 하는데 " + strength + "입니다.");
		}
		if (target == NewsTarget.MARKET && targetId != null) {
			throw new IllegalArgumentException("target이 MARKET이면 targetId는 null이어야 합니다: " + targetId);
		}
		if (target != NewsTarget.MARKET && (targetId == null || targetId.isBlank())) {
			throw new IllegalArgumentException("target이 " + target + "이면 targetId가 있어야 합니다.");
		}
	}
}
