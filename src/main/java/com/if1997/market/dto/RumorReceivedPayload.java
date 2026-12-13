package com.if1997.market.dto;

/** RUMOR_RECEIVED { turn, text }. 회사 코드·방향·진위는 담지 않는다 (S2). */
public record RumorReceivedPayload(int turn, String text) {
}
