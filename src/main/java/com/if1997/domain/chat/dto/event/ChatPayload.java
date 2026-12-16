package com.if1997.domain.chat.dto.event;

/** CHAT의 payload. sentAt은 서버가 받은 시각(epoch 밀리초)이다. */
public record ChatPayload(int seat, String nickname, String text, long sentAt) {
}
