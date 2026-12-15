package com.if1997.game.dto;

import tools.jackson.databind.JsonNode;

public record SpeedRequest(String requestId, JsonNode speed) {
}
