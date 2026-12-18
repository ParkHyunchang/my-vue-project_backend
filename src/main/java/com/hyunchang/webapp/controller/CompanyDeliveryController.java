package com.hyunchang.webapp.controller;

import com.hyunchang.webapp.dto.CompanyDeliveryDtos.*;
import com.hyunchang.webapp.service.CompanyDeliveryService;
import com.hyunchang.webapp.util.SecurityUtils;
import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/company/tasks/{id}/delivery")
@PreAuthorize("hasRole('ADMIN')")
public class CompanyDeliveryController {
    private final CompanyDeliveryService service;

    public CompanyDeliveryController(CompanyDeliveryService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<View> get(@PathVariable Long id) {
        return response(service.view(SecurityUtils.getCurrentUserId(), id));
    }

    @PostMapping
    public ResponseEntity<View> approve(
            @PathVariable Long id, @Valid @RequestBody Approval request) {
        return response(service.approve(SecurityUtils.getCurrentUserId(), id, request));
    }

    private ResponseEntity<View> response(View view) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(view);
    }
}
