package com.hyunchang.webapp.controller;

import com.hyunchang.webapp.dto.CompanyReviewEntryDtos.*;
import com.hyunchang.webapp.service.CompanyReviewEntryService;
import com.hyunchang.webapp.util.SecurityUtils;
import java.util.*;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class CompanyReviewEntryController {
    private final CompanyReviewEntryService service;

    public CompanyReviewEntryController(CompanyReviewEntryService service) {
        this.service = service;
    }

    @PostMapping("/api/admin/company/review-entry")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Ticket> issue(@RequestBody Request request) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(service.issue(SecurityUtils.getCurrentUserId(), request.password()));
    }

    @GetMapping("/api/company-worker/review-entries")
    @PreAuthorize("hasRole('COMPANY_WORKER')")
    public ResponseEntity<List<Entry>> entries() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(service.entries(SecurityUtils.getCurrentUserId()));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> rejected(ResponseStatusException exception) {
        return ResponseEntity.status(exception.getStatusCode())
                .cacheControl(CacheControl.noStore())
                .body(
                        Map.of(
                                "message",
                                Objects.requireNonNullElse(
                                        exception.getReason(), "요청을 처리할 수 없습니다.")));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> malformed() {
        return ResponseEntity.badRequest()
                .cacheControl(CacheControl.noStore())
                .body(Map.of("message", "본인 확인 요청 형식을 확인하세요."));
    }
}
