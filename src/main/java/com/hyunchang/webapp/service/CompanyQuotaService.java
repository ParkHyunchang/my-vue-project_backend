package com.hyunchang.webapp.service;

import com.hyunchang.webapp.entity.CompanyUsage;
import com.hyunchang.webapp.repository.CompanyUsageRepository;
import java.time.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CompanyQuotaService {
    public static final int LIMIT = 20;
    private final CompanyUsageRepository repository;

    public CompanyQuotaService(CompanyUsageRepository r) {
        repository = r;
    }

    private LocalDate day() {
        return LocalDate.now(ZoneId.of("Asia/Seoul"));
    }

    @Transactional(readOnly = true)
    public long used(String owner) {
        return repository.countByOwnerIdAndUsageDate(owner, day());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void reserve(String owner) {
        repository
                .lockOwner(owner)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        var today = day();
        if (repository.countByOwnerIdAndUsageDate(owner, today) >= LIMIT)
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "오늘 역할 실행 한도에 도달했습니다.");
        var row = new CompanyUsage();
        row.setOwnerId(owner);
        row.setUsageDate(today);
        row.setReservedAt(Instant.now());
        repository.saveAndFlush(row);
    }
}
