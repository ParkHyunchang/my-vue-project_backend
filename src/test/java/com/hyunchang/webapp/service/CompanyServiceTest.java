package com.hyunchang.webapp.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyunchang.webapp.dto.CompanyDtos.*;
import com.hyunchang.webapp.entity.CompanyTask;
import com.hyunchang.webapp.repository.CompanyTaskRepository;
import com.hyunchang.webapp.service.ai.AiProviderChain;
import java.util.*;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.web.server.ResponseStatusException;

class CompanyServiceTest {
    CompanyTaskRepository repository = mock(CompanyTaskRepository.class);
    CompanyQuotaService quota = mock(CompanyQuotaService.class);
    AiProviderChain ai = mock(AiProviderChain.class);
    CompanyService service;
    CompanyTask saved;

    @BeforeEach
    void setup() {
        service =
                new CompanyService(
                        repository, quota, ai, new ObjectMapper().findAndRegisterModules());
        when(repository.saveAndFlush(any()))
                .thenAnswer(
                        i -> {
                            saved = i.getArgument(0);
                            if (saved.getId() == null) saved.setId(1L);
                            else saved.setVersion(saved.getVersion() + 1);
                            return saved;
                        });
        when(repository.findByOwnerIdOrderByCreatedAtDescIdDesc("alice"))
                .thenAnswer(i -> saved == null ? List.of() : List.of(saved));
        when(repository.lockOwned(1L, "alice")).thenAnswer(i -> Optional.ofNullable(saved));
        when(repository.lockOwned(1L, "bob")).thenReturn(Optional.empty());
        when(ai.analyze(anyString(), eq(false)))
                .thenReturn(
                        new AiProviderChain.ChainResult(
                                true, "mock", "model", "Analysis only", null, List.of()));
    }

    Task create(String title) {
        return service.create("alice", new Create(title, "A clear brief")).tasks().getFirst();
    }

    Task act(String action, String text) {
        return service.action("alice", 1L, new Action(action, saved.getVersion(), text))
                .tasks()
                .getFirst();
    }

    @Test
    void routesMandatoryRolesAndNeverApprovesIncompleteReports() {
        var task = create("시장 조사");
        assertEquals(
                List.of("PLANNING", "VERIFICATION"),
                task.steps().stream().map(Step::role).toList());
        assertThrows(ResponseStatusException.class, () -> act("APPROVE", null));
        assertEquals("ACTIVE", act("RUN", null).status());
        assertEquals("REVIEW", act("RUN", null).status());
        assertEquals("APPROVED", act("APPROVE", null).status());
        verify(quota, times(2)).reserve("alice");
        assertThrows(ResponseStatusException.class, () -> act("RUN", null));
    }

    @Test
    void revisionsPersistAcrossEveryRoleAndCodexReportsAreExplicitlyAttributed() {
        create("웹 구현");
        act("RUN", null);
        act("REVISE", "Keep the existing API");
        var planned = act("RUN", null);
        assertEquals("Keep the existing API", planned.revisionBrief());
        act("RUN", null);
        var developed = act("CODEX_RESULT", "Actual supplied Codex report");
        assertEquals("CODEX_USER_SUBMITTED", developed.steps().get(2).provider());
        var reviewed = act("RUN", null);
        assertEquals("REVIEW", reviewed.status());
        assertEquals(1, reviewed.history().size());
        var prompts = ArgumentCaptor.forClass(String.class);
        verify(ai, times(4)).analyze(prompts.capture(), eq(false));
        assertTrue(prompts.getAllValues().getLast().contains("Keep the existing API"));
        assertTrue(prompts.getAllValues().getLast().contains("Actual supplied Codex report"));
    }

    @Test
    void failedOrBlankAiConsumesReservationWithoutCompletingStep() {
        create("연구");
        when(ai.analyze(anyString(), eq(false)))
                .thenReturn(
                        new AiProviderChain.ChainResult(
                                true, "mock", "model", " ", null, List.of()));
        var failed = act("RUN", null);
        assertEquals("ACTIVE", failed.status());
        assertEquals("", failed.steps().getFirst().report());
        assertFalse(failed.feedback().isBlank());
        verify(quota).reserve("alice");
        assertEquals(1, failed.version());
    }

    @Test
    void rejectsForeignTasksStaleVersionsInvalidCodexAndCanceledWork() {
        create("연구");
        assertThrows(
                ResponseStatusException.class,
                () -> service.action("bob", 1L, new Action("RUN", 0L, null)));
        assertThrows(
                ResponseStatusException.class,
                () -> service.action("alice", 1L, new Action("RUN", 99L, null)));
        assertThrows(ResponseStatusException.class, () -> act("CODEX_RESULT", "report"));
        act("CANCEL", null);
        assertThrows(ResponseStatusException.class, () -> act("RUN", null));
        verifyNoInteractions(ai);
        verify(quota, never()).reserve(anyString());
    }
}
