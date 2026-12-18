package com.hyunchang.webapp.service;

import com.hyunchang.webapp.dto.CompanyDtos.Create;
import com.hyunchang.webapp.entity.*;
import com.hyunchang.webapp.repository.*;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
@Transactional
public class OfficeRoutineService {
    private final OfficeRoutineRepository routines;
    private final UserRepository users;
    private final CompanyService company;

    public record Schedule(
            Long id, String title, String brief, int intervalDays, LocalDate nextDue) {}

    public static LocalDate today() {
        return LocalDate.now(ZoneId.of("Asia/Seoul"));
    }

    private User account(String owner) {
        return users.findByUserId(owner)
                .filter(u -> "ADMIN".equals(u.getRole()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
    }

    public List<Schedule> list(String owner) {
        return routines.findByAccountIdOrderByIdDesc(account(owner).getId()).stream()
                .map(
                        r ->
                                new Schedule(
                                        r.getId(),
                                        r.getTitle(),
                                        r.getBrief(),
                                        r.getIntervalDays(),
                                        r.getNextDue()))
                .toList();
    }

    public List<Schedule> add(String owner, Schedule input) {
        var user = account(owner);
        if (input == null
                || input.title() == null
                || input.title().isBlank()
                || input.title().length() > 200
                || input.brief() == null
                || input.brief().isBlank()
                || input.brief().length() > 12000
                || !Set.of(1, 7).contains(input.intervalDays())
                || input.nextDue() == null
                || !input.nextDue().isAfter(today()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var r = new OfficeRoutine();
        r.setOwnerId(owner);
        r.setAccountId(user.getId());
        r.setTitle(input.title().trim());
        r.setBrief(input.brief().trim());
        r.setIntervalDays(input.intervalDays());
        r.setNextDue(input.nextDue());
        routines.saveAndFlush(r);
        return list(owner);
    }

    public List<Schedule> remove(String owner, Long id) {
        var user = account(owner);
        var r =
                routines.lock(id)
                        .filter(row -> user.getId().equals(row.getAccountId()))
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        routines.delete(r);
        return list(owner);
    }

    // Enqueue one task after downtime. No provider call, approval or execution is scheduled.
    public void enqueue(Long id, LocalDate date) {
        var r = routines.lock(id).orElse(null);
        if (r == null || r.getNextDue().isAfter(date)) return;
        var owner =
                users.findById(r.getAccountId())
                        .filter(
                                u ->
                                        u.getUserId().equals(r.getOwnerId())
                                                && "ADMIN".equals(u.getRole()));
        if (owner.isEmpty()) return;
        company.create(r.getOwnerId(), new Create(r.getTitle(), r.getBrief()));
        long days = java.time.temporal.ChronoUnit.DAYS.between(r.getNextDue(), date);
        r.setNextDue(
                r.getNextDue().plusDays((days / r.getIntervalDays() + 1) * r.getIntervalDays()));
    }
}
