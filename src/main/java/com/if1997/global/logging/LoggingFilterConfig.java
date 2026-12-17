package com.if1997.global.logging;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** {@link RequestMdcFilter}를 게임 관련 REST 경로에만 등록한다 (F15-4). */
@Configuration
public class LoggingFilterConfig {

	@Bean
	public FilterRegistrationBean<RequestMdcFilter> requestMdcFilter() {
		FilterRegistrationBean<RequestMdcFilter> registration = new FilterRegistrationBean<>(new RequestMdcFilter());
		registration.addUrlPatterns("/api/games/*");
		return registration;
	}
}
