package com.if1997.contract.market;

import java.util.List;

/**
 * 고정 회사 데이터의 코드 목록. 모듈 6 시장 공개가 만든다 — data/companies.json이 유일한 출처다.
 * 회사 코드만 알면 되는 모듈(7 콘텐츠 데이터의 템플릿 검증, 8 원장의 주문 검증)이 시장 모듈의
 * 구현 클래스를 직접 보지 않도록 여기에 둔다.
 */
public interface CompanyCatalog {

	/** 모든 회사의 코드. 서버가 떠 있는 동안 바뀌지 않는다. */
	List<String> companyCodes();
}
