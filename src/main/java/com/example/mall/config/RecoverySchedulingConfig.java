package com.example.mall.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** 복구 배치를 켠 경우(mall.recovery.enabled=true)에만 스케줄링을 활성화한다. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "mall.recovery.enabled", havingValue = "true")
public class RecoverySchedulingConfig {
}
