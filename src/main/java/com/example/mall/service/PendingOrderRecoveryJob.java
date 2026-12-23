package com.example.mall.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * PENDING 복구를 주기적으로 실행한다. 기본은 꺼져 있다 (mall.recovery.enabled=true 일 때만 등록).
 * 꺼 두는 이유: 테스트가 PENDING 상태를 직접 관찰하므로 배치가 끼어들면 안 되고,
 * 운영에서도 stale-after 값을 정한 뒤에 켜는 것이 안전하다.
 */
@Component
@ConditionalOnProperty(name = "mall.recovery.enabled", havingValue = "true")
public class PendingOrderRecoveryJob {

    private static final Logger log = LoggerFactory.getLogger(PendingOrderRecoveryJob.class);

    private final PendingOrderRecoveryService recovery;

    public PendingOrderRecoveryJob(PendingOrderRecoveryService recovery) {
        this.recovery = recovery;
    }

    @Scheduled(fixedDelayString = "${mall.recovery.interval-ms:60000}",
            initialDelayString = "${mall.recovery.interval-ms:60000}")
    public void run() {
        try {
            recovery.recoverStale();
        } catch (RuntimeException e) {
            log.error("PENDING 복구 배치 실행 실패 (다음 주기에 다시 시도)", e);
        }
    }
}
