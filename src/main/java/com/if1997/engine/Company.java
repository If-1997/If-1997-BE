package com.if1997.engine;

import com.if1997.contract.model.BoomSector;

/**
 * 엔진 내부 시뮬레이션용 6개 회사 (PRD 초기 기획값의 6개 업종에 1:1 대응).
 * code는 추상 식별자일 뿐 실존 기업명이 아니다 — 전시용 이름은 모듈 6/7의 별도 데이터가 맡는다
 * ("company code는 이름과 분리합니다", docs/PRD.md "콘텐츠와 일정").
 * 수치는 플레이테스트 전 placeholder이며 팀 확인 후 조정한다.
 */
public enum Company {

	ELEC(BoomSector.EXPORT, 0.70, 0.20, 10_000L, 0.08),
	AUTO(BoomSector.EXPORT, 0.60, 0.30, 8_000L, 0.09),
	CONST(BoomSector.DOMESTIC, 0.10, 0.60, 5_000L, 0.10),
	BANK(BoomSector.DOMESTIC, 0.05, 0.70, 12_000L, 0.07),
	TELECOM(BoomSector.INTERNET, 0.20, 0.30, 6_000L, 0.12),
	RETAIL(BoomSector.DOMESTIC, 0.10, 0.20, 4_000L, 0.06);

	private final BoomSector boomSector;
	private final double exportRatio;
	private final double debtSensitivity;
	private final long basePrice;
	private final double volatility;

	Company(BoomSector boomSector, double exportRatio, double debtSensitivity, long basePrice, double volatility) {
		this.boomSector = boomSector;
		this.exportRatio = exportRatio;
		this.debtSensitivity = debtSensitivity;
		this.basePrice = basePrice;
		this.volatility = volatility;
	}

	public String code() {
		return name();
	}

	public BoomSector boomSector() {
		return boomSector;
	}

	/** 수출 비중 x_c. */
	public double exportRatio() {
		return exportRatio;
	}

	/** 빚 민감도 d_c. */
	public double debtSensitivity() {
		return debtSensitivity;
	}

	public long basePrice() {
		return basePrice;
	}

	/** 변동성 σ_c. */
	public double volatility() {
		return volatility;
	}
}
