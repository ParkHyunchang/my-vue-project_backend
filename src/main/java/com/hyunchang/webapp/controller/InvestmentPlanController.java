package com.hyunchang.webapp.controller;

import com.hyunchang.webapp.common.security.MenuAccessGuard;
import com.hyunchang.webapp.dto.InvestmentPlanDtos.*;
import com.hyunchang.webapp.service.InvestmentPlanService;
import com.hyunchang.webapp.util.SecurityUtils;
import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/investment-plans/{market}")
@PreAuthorize("hasRole('ADMIN')")
public class InvestmentPlanController {
    private final InvestmentPlanService service;
    private final MenuAccessGuard access;

    public InvestmentPlanController(InvestmentPlanService service, MenuAccessGuard access) {
        this.service = service;
        this.access = access;
    }

    @GetMapping("/diagnosis")
    public ResponseEntity<?> diagnosis(@PathVariable String market) {
        if (!access.hasAccess("/portfolio")) return access.forbidden();
        return response(service.diagnosis(market));
    }

    @GetMapping
    public ResponseEntity<?> view(@PathVariable String market) {
        if (!access.hasAccess("/portfolio")) return access.forbidden();
        return response(service.view(SecurityUtils.getCurrentUserId(), market));
    }

    @PostMapping
    public ResponseEntity<?> start(
            @PathVariable String market, @Valid @RequestBody StartRequest request) {
        if (!access.hasAccess("/portfolio")) return access.forbidden();
        return response(service.start(SecurityUtils.getCurrentUserId(), market, request));
    }

    @PostMapping("/observations")
    public ResponseEntity<?> observe(
            @PathVariable String market, @Valid @RequestBody ObservationRequest request) {
        if (!access.hasAccess("/portfolio")) return access.forbidden();
        return response(service.observe(SecurityUtils.getCurrentUserId(), market, request));
    }

    @PostMapping("/entries")
    public ResponseEntity<?> addEntry(
            @PathVariable String market, @Valid @RequestBody EntryRequest request) {
        if (!access.hasAccess("/portfolio")) return access.forbidden();
        return response(service.addEntry(SecurityUtils.getCurrentUserId(), market, request));
    }

    private ResponseEntity<?> response(Object value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
    }
}
