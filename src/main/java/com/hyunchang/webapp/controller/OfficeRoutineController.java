package com.hyunchang.webapp.controller;

import com.hyunchang.webapp.service.OfficeRoutineService;
import com.hyunchang.webapp.service.OfficeRoutineService.Schedule;
import com.hyunchang.webapp.util.SecurityUtils;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/company/routines")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class OfficeRoutineController {
    private final OfficeRoutineService service;

    @GetMapping
    public ResponseEntity<List<Schedule>> list() {
        return result(service.list(SecurityUtils.getCurrentUserId()));
    }

    @PostMapping
    public ResponseEntity<List<Schedule>> add(@RequestBody Schedule input) {
        return result(service.add(SecurityUtils.getCurrentUserId(), input));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<List<Schedule>> remove(@PathVariable Long id) {
        return result(service.remove(SecurityUtils.getCurrentUserId(), id));
    }

    private ResponseEntity<List<Schedule>> result(List<Schedule> rows) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(rows);
    }
}
