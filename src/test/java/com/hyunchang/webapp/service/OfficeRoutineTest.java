package com.hyunchang.webapp.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.hyunchang.webapp.dto.CompanyDtos.Create;
import com.hyunchang.webapp.entity.*;
import com.hyunchang.webapp.repository.*;
import java.time.LocalDate;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class OfficeRoutineTest {
    private final OfficeRoutineRepository routines = mock(OfficeRoutineRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final CompanyService company = mock(CompanyService.class);
    private final OfficeRoutineService service = new OfficeRoutineService(routines, users, company);
    private final LocalDate monday = LocalDate.of(2026, 12, 14);

    private OfficeRoutine setup(String role) {
        var r = new OfficeRoutine();
        r.setAccountId(2L);
        r.setOwnerId("owner");
        r.setTitle("weekly");
        r.setBrief("review");
        r.setNextDue(monday);
        r.setIntervalDays(7);
        when(routines.lock(4L)).thenReturn(Optional.of(r));
        when(users.findById(2L))
                .thenReturn(Optional.of(User.builder().id(2L).userId("owner").role(role).build()));
        return r;
    }

    @Test
    void downtimeCreatesOnePendingBriefAndPreservesWeekday() {
        var r = setup("ADMIN");
        service.enqueue(4L, monday.minusDays(1));
        verifyNoInteractions(company);
        service.enqueue(4L, monday.plusDays(17));
        service.enqueue(4L, monday.plusDays(17));
        verify(company).create("owner", new Create("weekly", "review"));
        verifyNoMoreInteractions(company);
        assertEquals(monday.plusDays(21), r.getNextDue());
    }

    @Test
    void demotionBlocksSchedulingAndOtherAdminCannotRemove() {
        setup("USER");
        service.enqueue(4L, monday);
        verifyNoInteractions(company);
        when(users.findByUserId("other"))
                .thenReturn(Optional.of(User.builder().id(3L).role("ADMIN").build()));
        assertEquals(
                404,
                assertThrows(ResponseStatusException.class, () -> service.remove("other", 4L))
                        .getStatusCode()
                        .value());
        verify(routines, never()).delete(any());
    }
}
