package com.if1997.game;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(GameLoopProperties.class)
public class GameLoopConfig {
}
