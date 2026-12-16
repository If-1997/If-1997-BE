package com.if1997.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import com.if1997.gateway.dto.event.EventEnvelope;

/** 클라이언트로 나가는 봉투의 JSON 모양이 PRD의 {type, roomId, seq, serverTime, payload}와 같은지 확인한다. */
class EventEnvelopeJsonTest {

	private final JsonMapper mapper = JsonMapper.builder().build();

	@Test
	@DisplayName("봉투 JSON은 type, roomId, seq, serverTime, payload 다섯 키만 가진다")
	@SuppressWarnings("unchecked")
	void serialize_hasExactlyPrdKeys_whenEnvelopeIsWritten() {
		EventEnvelope envelope = new EventEnvelope("CHAT", "room-1", 7L, 1_700_000_000_000L, Map.of("text", "안녕"));

		Map<String, Object> json = mapper.readValue(mapper.writeValueAsString(envelope), Map.class);

		assertThat(json).containsOnlyKeys("type", "roomId", "seq", "serverTime", "payload");
		assertThat(json.get("type")).isEqualTo("CHAT");
		assertThat(json.get("roomId")).isEqualTo("room-1");
		assertThat(((Number) json.get("seq")).longValue()).isEqualTo(7L);
		assertThat(((Number) json.get("serverTime")).longValue()).isEqualTo(1_700_000_000_000L);
		assertThat(json.get("payload")).isEqualTo(Map.of("text", "안녕"));
	}

	@Test
	@DisplayName("방이 없는 오류 이벤트는 roomId가 null이고 seq가 0으로 나간다")
	@SuppressWarnings("unchecked")
	void serialize_keepsNullRoomIdAndZeroSeq_whenErrorHasNoRoom() {
		EventEnvelope envelope = new EventEnvelope("ERROR", null, 0L, 1L, Map.of("code", "INVALID_REQUEST"));

		Map<String, Object> json = mapper.readValue(mapper.writeValueAsString(envelope), Map.class);

		assertThat(json).containsEntry("roomId", null);
		assertThat(((Number) json.get("seq")).longValue()).isZero();
	}
}
