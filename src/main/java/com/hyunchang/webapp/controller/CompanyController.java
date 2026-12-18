package com.hyunchang.webapp.controller;

import com.hyunchang.webapp.dto.CompanyDtos.*;
import com.hyunchang.webapp.service.CompanyService;
import com.hyunchang.webapp.util.SecurityUtils;
import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/company")
@PreAuthorize("hasRole('ADMIN')")
public class CompanyController {
    private final CompanyService service;

    public CompanyController(CompanyService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<View> view() {
        return response(service.view(SecurityUtils.getCurrentUserId()));
    }

    @PostMapping("/tasks")
    public ResponseEntity<View> create(@Valid @RequestBody Create request) {
        return response(service.create(SecurityUtils.getCurrentUserId(), request));
    }

    @PostMapping("/tasks/{id}/actions")
    public ResponseEntity<View> action(@PathVariable Long id, @Valid @RequestBody Action request) {
        return response(service.action(SecurityUtils.getCurrentUserId(), id, request));
    }

    private ResponseEntity<View> response(View value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
    }
}
