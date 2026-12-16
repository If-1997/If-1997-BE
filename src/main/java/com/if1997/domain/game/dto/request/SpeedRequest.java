package com.if1997.domain.game.dto.request;

import tools.jackson.databind.JsonNode;

public record SpeedRequest(String requestId, JsonNode speed) {
}
