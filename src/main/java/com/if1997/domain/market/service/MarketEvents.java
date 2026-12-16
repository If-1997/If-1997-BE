package com.if1997.domain.market.service;

/** 시장 공개(6)가 RoomBroadcaster로 보내는 이벤트 이름 (PRD 모듈 6 API 표). */
final class MarketEvents {

	static final String NEWS_PUBLISHED = "NEWS_PUBLISHED";
	static final String RUMOR_RECEIVED = "RUMOR_RECEIVED";
	static final String CANDLE = "CANDLE";
	static final String COMPANY_DEFAULTED = "COMPANY_DEFAULTED";

	private MarketEvents() {
	}
}
