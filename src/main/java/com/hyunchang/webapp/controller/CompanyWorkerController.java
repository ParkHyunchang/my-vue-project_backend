package com.hyunchang.webapp.controller;

import com.hyunchang.webapp.dto.CompanyDeliveryDtos.*;
import com.hyunchang.webapp.service.CompanyDeliveryService;
import com.hyunchang.webapp.util.SecurityUtils;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/company-worker")
@PreAuthorize("hasRole('COMPANY_WORKER')")
public class CompanyWorkerController {
    private final CompanyDeliveryService service;

    public CompanyWorkerController(CompanyDeliveryService service) {
        this.service = service;
    }

    @PostMapping("/claim")
    public ResponseEntity<Claim> claim() {
        var result = service.claim(SecurityUtils.getCurrentUserId());
        return result == null
                ? ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build()
                : ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }

    @GetMapping("/live")
    public ResponseEntity<List<Live>> live() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(service.live(SecurityUtils.getCurrentUserId()));
    }

    @PostMapping("/tasks/{id}/progress")
    public ResponseEntity<View> progress(
            @PathVariable Long id, @Valid @RequestBody Progress request) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(service.progress(SecurityUtils.getCurrentUserId(), id, request));
    }
}
