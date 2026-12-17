package com.if1997.domain.room.dto.request;

import tools.jackson.databind.JsonNode;

import com.if1997.contract.model.GameMode;

public record CreateRoomRequest(GameMode mode, JsonNode maxPlayers) {
}
