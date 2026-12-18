package com.hyunchang.webapp.controller;

import com.hyunchang.webapp.dto.CompanyBuildDtos.*;
import com.hyunchang.webapp.service.CompanyBuildStore;
import com.hyunchang.webapp.util.SecurityUtils;
import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/company/tasks/{id}/build")
@PreAuthorize("hasRole('ADMIN')")
public class CompanyBuildController {
    private final CompanyBuildStore service;

    public CompanyBuildController(CompanyBuildStore service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<View> view(@PathVariable Long id) {
        return response(service.view(SecurityUtils.getCurrentUserId(), id));
    }

    @PostMapping
    public ResponseEntity<View> action(@PathVariable Long id, @Valid @RequestBody Action input) {
        return response(service.action(SecurityUtils.getCurrentUserId(), id, input));
    }

    private ResponseEntity<View> response(View v) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(v);
    }
}
