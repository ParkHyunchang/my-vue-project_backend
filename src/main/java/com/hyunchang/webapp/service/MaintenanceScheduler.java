package com.hyunchang.webapp.service;

import com.hyunchang.webapp.repository.CompanyTaskRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class MaintenanceScheduler {
    private static final Logger log = LoggerFactory.getLogger(MaintenanceScheduler.class);
    private final CompanyTaskRepository repository;
    private final MaintenanceService maintenance;

    public MaintenanceScheduler(CompanyTaskRepository repository, MaintenanceService maintenance) {
        this.repository = repository;
        this.maintenance = maintenance;
    }

    @Scheduled(fixedDelay = 3600000, initialDelay = 60000)
    public void checkApproved() {
        int page = 0;
        while (true) {
            var tasks =
                    repository.findByStatusOrderByIdAsc("APPROVED", PageRequest.of(page++, 100));
            for (var task : tasks) {
                try {
                    maintenance.check(task.getId(), task.getOwnerId());
                } catch (RuntimeException e) {
                    log.warn("Maintenance check failed for task {}", task.getId());
                }
            }
            if (!tasks.hasNext()) return;
        }
    }
}
