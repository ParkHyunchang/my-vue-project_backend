package com.hyunchang.webapp.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.hyunchang.webapp.controller.MaintenanceController;
import com.hyunchang.webapp.entity.CompanyTask;
import com.hyunchang.webapp.repository.CompanyTaskRepository;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.*;
import org.springframework.security.access.prepost.PreAuthorize;

class MaintenanceSchedulerTest {
    @Test
    void checksExistingApprovedTasksAcrossPagesAndContinuesAfterOneFailure() {
        var repository = mock(CompanyTaskRepository.class);
        var service = mock(MaintenanceService.class);
        var a = new CompanyTask();
        a.setId(1L);
        a.setOwnerId("alice");
        var b = new CompanyTask();
        b.setId(2L);
        b.setOwnerId("bob");
        when(repository.findByStatusOrderByIdAsc("APPROVED", PageRequest.of(0, 100)))
                .thenReturn(new SliceImpl<>(List.of(a), PageRequest.of(0, 100), true));
        when(repository.findByStatusOrderByIdAsc("APPROVED", PageRequest.of(1, 100)))
                .thenReturn(new SliceImpl<>(List.of(b), PageRequest.of(1, 100), false));
        doThrow(new IllegalStateException("invalid payload")).when(service).check(1L, "alice");
        new MaintenanceScheduler(repository, service).checkApproved();
        verify(service).check(1L, "alice");
        verify(service).check(2L, "bob");
        verifyNoMoreInteractions(service);
    }

    @Test
    void maintenanceEndpointsRequireAdmin() {
        assertEquals(
                "hasRole('ADMIN')",
                MaintenanceController.class.getAnnotation(PreAuthorize.class).value());
    }
}
