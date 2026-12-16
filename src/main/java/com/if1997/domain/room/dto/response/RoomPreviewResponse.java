package com.if1997.domain.room.dto.response;

import com.if1997.domain.room.service.RoomStatus;

/** 초대 링크 미리보기. 방장이 없으면(모두 나간 방) hostNickname은 null이다. */
public record RoomPreviewResponse(String hostNickname, int playerCount, int maxPlayers, RoomStatus status) {
}
