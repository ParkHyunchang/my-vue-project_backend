package com.hyunchang.webapp.controller;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class InvestmentPlanExceptionHandlerTest {
    @Test
    void curatedReasonIsAvailableToClientWithoutGlobalErrorSettings() {
        var result =
                new InvestmentPlanExceptionHandler()
                        .expected(
                                new ResponseStatusException(HttpStatus.CONFLICT, "입금 확인 후 관측하세요."));
        assertEquals(409, result.getStatusCode().value());
        assertEquals("입금 확인 후 관측하세요.", result.getBody().get("message"));
        assertEquals("no-store", result.getHeaders().getCacheControl());
    }

    @Test
    void databaseCollisionNeverExposesPrivateSqlContents() {
        var result =
                new InvestmentPlanExceptionHandler()
                        .conflict(
                                new DataIntegrityViolationException(
                                        "private-user-and-financial-payload"));
        assertEquals(409, result.getStatusCode().value());
        assertFalse(result.getBody().toString().contains("private-user"));
    }
}
