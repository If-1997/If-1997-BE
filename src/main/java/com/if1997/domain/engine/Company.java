package com.if1997.domain.engine;

import com.if1997.contract.model.BoomSector;

/**
 * 엔진 내부 시뮬레이션용 9개 회사(이슈 #99에서 6→9개로 확장). code·basePrice는 PR #28(이슈 #24,
 * {@code src/main/resources/data/companies.json})과 같은 값을 쓴다 — 전시용 데이터(모듈 6)와
 * 시세 키가 어긋나면 안 되기 때문이다.
 * exportRatio(x_c)·debtSensitivity(d_c)는 data/companies.json에 없는 엔진 전용 수치라,
 * 같은 파일의 exportLevel/debtLevel(LOW/MEDIUM/HIGH)을 0.2/0.5/0.8로 매핑해 도출했다 —
 * 임의의 숫자가 아니라 전시 데이터와 논리적으로 맞춘 값이다. 플레이테스트 후 조정 가능.
 * 변동성(σ_c)은 이슈 #99부터 고정값이 아니다 — 회사마다 매 판 독립적으로 랜덤하게 정해지고
 * 그 판(10턴) 동안 유지된다({@link StockPriceEngine}의 VOLATILITY_MIN/MAX 참고). 그래서
 * 여기엔 더 이상 volatility 필드가 없다.
 */
public enum Company {

	NEULBOM(BoomSector.INTERNET, 0.8, 0.5, 35_000L),
	BYEOLBIT(BoomSector.EXPORT, 0.8, 0.8, 55_000L),
	TAESAN(BoomSector.DOMESTIC, 0.2, 0.8, 20_000L),
	DAON(BoomSector.DOMESTIC, 0.2, 0.5, 45_000L),
	ONNURI(BoomSector.INTERNET, 0.2, 0.2, 60_000L),
	PUREUN(BoomSector.DOMESTIC, 0.2, 0.2, 15_000L),
	GEUMBYEOL(BoomSector.EXPORT, 0.8, 0.5, 50_000L),
	HANBYEOL(BoomSector.EXPORT, 0.8, 0.8, 70_000L),
	SAEBYEOL(BoomSector.INTERNET, 0.2, 0.8, 25_000L);

	private final BoomSector boomSector;
	private final double exportRatio;
	private final double debtSensitivity;
	private final long basePrice;

	Company(BoomSector boomSector, double exportRatio, double debtSensitivity, long basePrice) {
		this.boomSector = boomSector;
		this.exportRatio = exportRatio;
		this.debtSensitivity = debtSensitivity;
		this.basePrice = basePrice;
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
}
