package com.if1997.domain.market.dto.event;

import java.util.Map;

/** CANDLE { turn, week, companies: { code: { open, high, low, close } } }. */
public record CandlePayload(int turn, int week, Map<String, CandleDto> companies) {

	public record CandleDto(long open, long high, long low, long close) {
	}
}
