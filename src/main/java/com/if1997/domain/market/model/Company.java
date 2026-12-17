package com.if1997.domain.market.model;

import java.math.BigDecimal;
import java.util.Objects;

/** 기획서의 고정 회사 데이터 (PRD "고정 데이터"). 서버 시작 시 JSON에서 한 번 읽어 그대로 쓴다. */
public record Company(
		String code,
		String name,
		Sector sector,
		DebtLevel debtLevel,
		ExportLevel exportLevel,
		long basePrice,
		/** 참고용 수치일 뿐 더는 쓰이지 않는다 — 엔진(`domain.engine.StockPriceEngine`)은 이슈 #99부터
		 * 회사별 변동성을 판마다 독립적으로 랜덤 추첨하고, 이 필드를 읽지 않는다. */
		BigDecimal volatility) {

	public Company {
		Objects.requireNonNull(code, "code는 필수입니다.");
		Objects.requireNonNull(name, "name은 필수입니다.");
		Objects.requireNonNull(sector, "sector는 필수입니다.");
		Objects.requireNonNull(debtLevel, "debtLevel은 필수입니다.");
		Objects.requireNonNull(exportLevel, "exportLevel은 필수입니다.");
		Objects.requireNonNull(volatility, "volatility는 필수입니다.");
		if (code.isBlank()) {
			throw new IllegalArgumentException("code는 빈 문자열일 수 없습니다.");
		}
		if (name.isBlank()) {
			throw new IllegalArgumentException("name은 빈 문자열일 수 없습니다.");
		}
	}
}
