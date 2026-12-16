package com.if1997.gateway.dto.request;

/** 클라이언트가 /app/rooms/{roomId}/chat으로 보내는 본문. 길이와 빈 값 검사는 ChatService가 한다. */
public record ChatMessageRequest(String text) {
}
