package com.example.demo.finance;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "moneyplan.auto-saving.scheduler", havingValue = "true", matchIfMissing = true)
class AutoSavingJob {
    private static final Logger log = LoggerFactory.getLogger(AutoSavingJob.class);
    private final AutoSavingService service;

    AutoSavingJob(AutoSavingService service) {
        this.service = service;
    }

    // 서버 중단이나 동시 수정으로 누락된 달도 다음 실행에서 처리한다.
    @Scheduled(cron = "0 5 * * * *", zone = "Asia/Seoul")
    void process() {
        for (var pending : service.pending()) {
            try {
                service.execute(pending.month(), pending.version());
            } catch (RuntimeException e) {
                log.warn("월말 자동 적립 재시도 예정 (월 {}, 오류 {})", pending.month(), e.getClass().getSimpleName());
            }
        }
    }
}
