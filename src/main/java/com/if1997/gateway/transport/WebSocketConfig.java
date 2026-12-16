package com.if1997.gateway.transport;

import java.util.Arrays;

import jakarta.annotation.PreDestroy;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.StompWebSocketEndpointRegistration;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;

import com.if1997.contract.auth.SessionAccess;
import com.if1997.contract.room.RoomAccess;

/**
 * 모듈 2 게이트웨이의 STOMP 설정 (PRD "WebSocket 프로토콜").
 * 접속 주소는 /ws, 하트비트는 10초, 방 공개 이벤트는 /topic/rooms/{roomId}, 개인 이벤트는 /user/queue/events,
 * 클라이언트가 보내는 것은 /app/... 이다.
 *
 * 하트비트용 스케줄러는 @Scheduled가 쓰는 스케줄러와 섞이지 않게 빈으로 등록하지 않고 여기서만 들고 있는다.
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

	static final String ENDPOINT = "/ws";
	static final String APP_PREFIX = "/app";
	static final long HEARTBEAT_MILLIS = 10_000;

	private final SessionAccess jwtService;
	private final RoomAccess roomRegistry;
	private final String[] allowedOriginPatterns;
	private final ThreadPoolTaskScheduler heartbeatScheduler = new ThreadPoolTaskScheduler();

	public WebSocketConfig(SessionAccess jwtService, RoomAccess roomRegistry,
			@Value("${if1997.gateway.allowed-origin-patterns:}") String allowedOriginPatterns) {
		this.jwtService = jwtService;
		this.roomRegistry = roomRegistry;
		this.allowedOriginPatterns = Arrays.stream(allowedOriginPatterns.split(","))
				.map(String::trim)
				.filter(pattern -> !pattern.isEmpty())
				.toArray(String[]::new);
	}

	@Override
	public void registerStompEndpoints(StompEndpointRegistry registry) {
		StompWebSocketEndpointRegistration endpoint = registry.addEndpoint(ENDPOINT)
				.setHandshakeHandler(new PrincipalHandshakeHandler())
				.addInterceptors(new CookieJwtHandshakeInterceptor(jwtService, roomRegistry));
		// 비워 두면 같은 출처만 허용한다. 운영은 Nginx 뒤 같은 도메인이라 비워 둔다.
		if (allowedOriginPatterns.length > 0) {
			endpoint.setAllowedOriginPatterns(allowedOriginPatterns);
		}
	}

	@Override
	public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
		registration.addDecoratorFactory(handler -> new AuthenticatedSocketHandler(handler, jwtService));
	}

	@Override
	public void configureClientInboundChannel(ChannelRegistration registration) {
		registration.interceptors(new SubscriptionAuthorizationInterceptor(roomRegistry));
	}

	@Override
	public void configureMessageBroker(MessageBrokerRegistry registry) {
		heartbeatScheduler.setPoolSize(1);
		heartbeatScheduler.setThreadNamePrefix("stomp-heartbeat-");
		heartbeatScheduler.initialize();

		registry.setApplicationDestinationPrefixes(APP_PREFIX);
		registry.enableSimpleBroker("/topic", "/queue")
				.setHeartbeatValue(new long[] { HEARTBEAT_MILLIS, HEARTBEAT_MILLIS })
				.setTaskScheduler(heartbeatScheduler);
		// 같은 세션에서는 보낸 순서대로 나가게 한다. 느린 클라이언트의 전송 버퍼 한도가 적용되지 않는 대신이다.
		registry.setPreservePublishOrder(true);
	}

	@PreDestroy
	void shutdownHeartbeatScheduler() {
		heartbeatScheduler.shutdown();
	}
}
