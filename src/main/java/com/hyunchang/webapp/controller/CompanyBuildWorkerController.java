package com.hyunchang.webapp.controller;

import com.hyunchang.webapp.dto.CompanyBuildDtos.*;
import com.hyunchang.webapp.service.CompanyBuildStore;
import com.hyunchang.webapp.util.SecurityUtils;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/company-worker/builds")
@PreAuthorize("hasRole('COMPANY_WORKER')")
public class CompanyBuildWorkerController {
    private final CompanyBuildStore service;

    public CompanyBuildWorkerController(CompanyBuildStore service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<List<Manifest>> list() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(service.manifests(SecurityUtils.getCurrentUserId()));
    }

    @PostMapping("/{id}/result")
    public ResponseEntity<Void> result(@PathVariable Long id, @Valid @RequestBody Result input) {
        service.result(SecurityUtils.getCurrentUserId(), id, input);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
