package com.hyunchang.webapp.service;

import com.hyunchang.webapp.repository.OfficeRoutineRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class OfficeRoutineScheduler {
    private final OfficeRoutineRepository routines;
    private final OfficeRoutineService service;

    @Scheduled(cron = "0 */15 9-23 * * *", zone = "Asia/Seoul")
    public void check() {
        var date = OfficeRoutineService.today();
        for (var id : routines.due(date)) {
            try {
                service.enqueue(id, date);
            } catch (RuntimeException failure) {
                log.warn("Office routine {} deferred ({})", id, failure.getClass().getSimpleName());
            }
        }
    }
}
