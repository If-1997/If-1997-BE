package com.if1997.common.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** 서버 타이머(@Scheduled)를 켠다. 방치된 혼자 하기 방 정리(F3-4)가 쓴다. */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
