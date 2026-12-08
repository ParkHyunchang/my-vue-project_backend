package com.hyunchang.webapp.controller;

import com.hyunchang.webapp.common.security.MenuAccessGuard;
import com.hyunchang.webapp.dto.InvestmentProposalDtos.Confirmation;
import com.hyunchang.webapp.service.InvestmentProposalService;
import com.hyunchang.webapp.util.SecurityUtils;
import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/investment-plans/{market}/proposals")
@PreAuthorize("hasRole('ADMIN')")
public class InvestmentProposalController {
    private final InvestmentProposalService service;
    private final MenuAccessGuard access;

    public InvestmentProposalController(InvestmentProposalService service, MenuAccessGuard access) {
        this.service = service;
        this.access = access;
    }

    private ResponseEntity<?> response(Object body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    @GetMapping
    public ResponseEntity<?> list(@PathVariable String market) {
        if (!access.hasAccess("/portfolio")) return access.forbidden();
        return response(service.list(SecurityUtils.getCurrentUserId(), market));
    }

    @PostMapping
    public ResponseEntity<?> generate(
            @PathVariable String market, @Valid @RequestBody Confirmation request) {
        if (!access.hasAccess("/portfolio")) return access.forbidden();
        return response(
                service.generate(SecurityUtils.getCurrentUserId(), market, request.confirmation()));
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<?> approve(
            @PathVariable String market,
            @PathVariable Long id,
            @Valid @RequestBody Confirmation request) {
        if (!access.hasAccess("/portfolio")) return access.forbidden();
        return response(
                service.approve(
                        SecurityUtils.getCurrentUserId(), market, id, request.confirmation()));
    }

    @PostMapping("/{id}/reject")
    public ResponseEntity<?> reject(@PathVariable String market, @PathVariable Long id) {
        if (!access.hasAccess("/portfolio")) return access.forbidden();
        return response(service.reject(SecurityUtils.getCurrentUserId(), market, id));
    }
}
