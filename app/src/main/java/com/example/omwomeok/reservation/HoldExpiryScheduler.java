package com.example.omwomeok.reservation;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** 5분이 지난 임시 예약을 주기적으로 정리함 (ADR-010). 테스트에서는 꺼 두고 직접 호출함. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "app.hold-cleanup.enabled", havingValue = "true", matchIfMissing = true)
class HoldExpiryScheduler {

    private final ReservationService service;

    HoldExpiryScheduler(ReservationService service) {
        this.service = service;
    }

    @Scheduled(fixedDelayString = "${app.hold-cleanup.interval-ms:30000}")
    void expire() {
        service.expireHolds();
    }
}
