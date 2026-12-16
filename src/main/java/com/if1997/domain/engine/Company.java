package com.if1997.domain.engine;

import com.if1997.contract.model.BoomSector;

/**
 * 엔진 내부 시뮬레이션용 6개 회사. code·basePrice·volatility는 PR #28(이슈 #24,
 * {@code src/main/resources/data/companies.json})과 같은 값을 쓴다 — 전시용 데이터(모듈 6)와
 * 시세 키가 어긋나면 안 되기 때문이다.
 * exportRatio(x_c)·debtSensitivity(d_c)는 data/companies.json에 없는 엔진 전용 수치라,
 * 같은 파일의 exportLevel/debtLevel(LOW/MEDIUM/HIGH)을 0.2/0.5/0.8로 매핑해 도출했다 —
 * 임의의 숫자가 아니라 전시 데이터와 논리적으로 맞춘 값이다. 플레이테스트 후 조정 가능.
 */
public enum Company {

	NEULBOM(BoomSector.EXPORT, 0.8, 0.5, 12_000L, 0.15),
	BYEOLBIT(BoomSector.EXPORT, 0.8, 0.8, 18_500L, 0.18),
	TAESAN(BoomSector.DOMESTIC, 0.2, 0.8, 9_000L, 0.22),
	DAON(BoomSector.DOMESTIC, 0.2, 0.5, 15_000L, 0.10),
	ONNURI(BoomSector.INTERNET, 0.2, 0.2, 20_000L, 0.20),
	PUREUN(BoomSector.DOMESTIC, 0.2, 0.2, 6_000L, 0.08);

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

	/**
	 * 변동성 σ_c — data/companies.json의 관행대로 **연 단위(annualized)** 값이다. 주 단위 표준편차로
	 * 쓰려면 {@code / Math.sqrt(52)}로 환산해야 한다 ({@link StockPriceEngine} 참고). 이 값을
	 * 바로 주 단위 표준편차로 썼다가 연 환산 변동성이 58~159%가 되는 버그가 있었다.
	 */
	public double volatility() {
		return volatility;
	}
}
