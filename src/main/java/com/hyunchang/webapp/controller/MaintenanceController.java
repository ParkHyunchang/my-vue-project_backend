package com.hyunchang.webapp.controller;

import com.hyunchang.webapp.dto.MaintenanceDtos.*;
import com.hyunchang.webapp.service.MaintenanceService;
import com.hyunchang.webapp.util.SecurityUtils;
import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/company/maintenance")
@PreAuthorize("hasRole('ADMIN')")
public class MaintenanceController {
    private final MaintenanceService service;

    public MaintenanceController(MaintenanceService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<View> view() {
        return response(service.view(SecurityUtils.getCurrentUserId()));
    }

    @PostMapping("/recheck")
    public ResponseEntity<View> recheck() {
        return response(service.recheck(SecurityUtils.getCurrentUserId()));
    }

    @PostMapping("/tasks/{id}/issues/{issueId}/actions")
    public ResponseEntity<View> action(
            @PathVariable Long id,
            @PathVariable String issueId,
            @Valid @RequestBody Action action) {
        return response(service.action(SecurityUtils.getCurrentUserId(), id, issueId, action));
    }

    private ResponseEntity<View> response(View view) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(view);
    }
}
