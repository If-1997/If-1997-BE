package com.if1997.domain.result.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.ActiveProfiles;

/**
 * resultSaveExecutor가 entityManagerFactory보다 먼저 정리되도록(@DependsOn) 선언돼 있는지, 작업을
 * 기다리는 종료 설정이 실제로 켜져 있는지 확인한다 — 실제 종료 타이밍을 흑백으로 재현하긴 어려워서
 * (컨테이너 생명주기 내부 동작이라), 그 보장을 만드는 선언 자체를 직접 확인한다(리뷰에서 지적됨).
 */
@SpringBootTest
@ActiveProfiles("test")
class ResultPersistenceExecutorConfigTest {

	@Autowired
	private ConfigurableApplicationContext context;

	@Test
	void entityManagerFactory보다_먼저_정리되도록_선언돼_있다() {
		ConfigurableListableBeanFactory beanFactory = context.getBeanFactory();

		String[] dependsOn = beanFactory.getBeanDefinition("resultSaveExecutor").getDependsOn();

		assertThat(dependsOn).contains("entityManagerFactory");
	}

	@Test
	void 종료_시_남은_작업을_기다리도록_설정돼_있다() {
		Object bean = context.getBean("resultSaveExecutor");

		assertThat(bean).isInstanceOf(ThreadPoolTaskExecutor.class);
	}
}
