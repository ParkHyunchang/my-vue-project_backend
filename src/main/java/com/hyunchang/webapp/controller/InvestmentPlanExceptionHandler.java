package com.hyunchang.webapp.controller;

import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Exposes only our curated conflict reasons, never SQL/account/provider error contents. */
@RestControllerAdvice(
        assignableTypes = {InvestmentPlanController.class, InvestmentProposalController.class})
@Order(Ordered.HIGHEST_PRECEDENCE)
public class InvestmentPlanExceptionHandler {
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> expected(ResponseStatusException exception) {
        return ResponseEntity.status(exception.getStatusCode())
                .cacheControl(CacheControl.noStore())
                .body(
                        Map.of(
                                "message",
                                exception.getReason() == null
                                        ? "요청을 처리할 수 없습니다."
                                        : exception.getReason()));
    }

    @ExceptionHandler({
        DataIntegrityViolationException.class,
        OptimisticLockingFailureException.class
    })
    public ResponseEntity<Map<String, String>> conflict(RuntimeException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .cacheControl(CacheControl.noStore())
                .body(Map.of("message", "다른 요청에서 이미 처리했거나 같은 기록이 있습니다. 새로 조회해 결과를 확인하세요."));
    }
}
