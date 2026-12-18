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
        return service.action(
                        "alice",
                        1L,
                        new Action(
                                action,
                                saved.getVersion(),
                                text,
                                List.of("REWORK", "DECIDE").contains(action) ? "PLANNING" : null))
                .tasks()
                .getFirst();
    }

    @Test
    void actionsPreserveLinkedMaintenancePayload() throws Exception {
        create("시장 조사");
        var mapper = new ObjectMapper().findAndRegisterModules();
        var payload =
                (com.fasterxml.jackson.databind.node.ObjectNode)
                        mapper.readTree(saved.getPayload());
        payload.putObject("maintenance").put("sourceTaskId", 42L).put("sourceIssueId", "stable-id");
        saved.setPayload(mapper.writeValueAsString(payload));
        var before = mapper.readTree(saved.getPayload()).path("maintenance");
        act("RUN", null);
        assertEquals(before, mapper.readTree(saved.getPayload()).path("maintenance"));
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
    void everyDepartmentReceivesRuntimeRoleAndConcreteReportContract() {
        create("웹 구현");
        for (int i = 0; i < 4; i++) act("RUN", null);
        var prompts = ArgumentCaptor.forClass(String.class);
        verify(ai, times(4)).analyze(prompts.capture(), eq(false));
        var departments = List.of("웹 AI 기획 부서", "웹 AI 디자인 부서", "웹 AI 개발 부서", "웹 AI 검증 부서");
        for (int i = 0; i < 4; i++) {
            var prompt = prompts.getAllValues().get(i);
            assertTrue(prompt.contains(departments.get(i)));
            assertTrue(prompt.indexOf("## 핵심 요약") < prompt.indexOf("## 업무 결과"));
            assertTrue(prompt.indexOf("## 업무 결과") < prompt.indexOf("## 추천과 근거"));
            assertTrue(prompt.indexOf("## 추천과 근거") < prompt.indexOf("## 대표 결정 사항"));
            assertTrue(prompt.contains("정확히 하나"));
            assertTrue(prompt.contains("[추천]"));
            assertTrue(prompt.contains("결정 불필요"));
            assertTrue(prompt.contains("수행했다고 주장하지 마세요"));
            assertFalse(prompt.contains("먼저 STATUS.md"));
            assertFalse(prompt.contains("npm run test:isolated"));
            if (i > 0) assertTrue(prompt.contains("이전 역할 PLANNING"));
        }
        assertTrue(prompts.getAllValues().getFirst().contains("사업 후보 TOP3"));
    }

    @Test
    void fullUserDeliverablesAndPriorReportConclusionsReachProvider() {
        service.create(
                "alice", new Create("사업 웹 기획", "요청 " + "가".repeat(6100) + " 마지막 필수 산출물 TOP3"));
        when(ai.analyze(anyString(), eq(false)))
                .thenReturn(
                        new AiProviderChain.ChainResult(
                                true,
                                "mock",
                                "model",
                                "보고서 시작" + "나".repeat(4000) + " 선택안 2 | 비용 절감 [추천]",
                                null,
                                List.of()));
        act("RUN", null);
        act("RUN", null);
        var prompts = ArgumentCaptor.forClass(String.class);
        verify(ai, times(2)).analyze(prompts.capture(), eq(false));
        assertTrue(prompts.getAllValues().getFirst().contains("마지막 필수 산출물 TOP3"));
        var nextPrompt = prompts.getAllValues().getLast();
        assertTrue(nextPrompt.contains("보고서 시작"));
        assertTrue(nextPrompt.contains("선택안 2 | 비용 절감 [추천]"));
        assertTrue(nextPrompt.contains("중간 생략"));
    }

    @Test
    void activityLogPersistsRolesRevisionLinksAndSuccessfulActions() {
        create("웹 구현");
        act("RUN", null);
        act("DECIDE", "방향 선택");
        act("RUN", null);
        act("CODEX_RESULT", "Codex result");
        act("RUN", null);
        act("APPROVE", null);
        act("REVISE", "다시 검토");
        act("RUN", null);
        act("REWORK", "범위 축소");
        var result = act("CANCEL", null);
        assertEquals(
                List.of(
                        "CREATE",
                        "RUN",
                        "DECIDE",
                        "RUN",
                        "CODEX_RESULT",
                        "RUN",
                        "APPROVE",
                        "REVISE",
                        "RUN",
                        "REWORK",
                        "CANCEL"),
                result.activities().stream().map(Activity::action).toList());
        assertEquals("PLANNING", result.activities().get(1).role());
        assertEquals("DEVELOPMENT", result.activities().get(4).role());
        assertEquals(1, result.activities().get(2).revision());
        assertEquals(2, result.activities().get(7).revision());
        assertEquals(3, result.activities().get(9).revision());
        assertNull(result.activities().getFirst().revision());
        assertNull(result.activities().getLast().role());
        assertTrue(result.activities().stream().allMatch(a -> a.recordedAt() != null));
        assertEquals(result.updatedAt(), result.activities().getLast().recordedAt());
        assertEquals(result.activities(), service.view("alice").tasks().getFirst().activities());
        String before = saved.getPayload();
        assertThrows(ResponseStatusException.class, () -> act("RUN", null));
        assertEquals(before, saved.getPayload());
    }

    @Test
    void failedRunsAreLoggedAndOnlyLatestTwoHundredActivitiesRemain() {
        create("조사");
        when(ai.analyze(anyString(), eq(false)))
                .thenThrow(new IllegalStateException("provider failed"));
        for (int i = 0; i < 202; i++) act("RUN", null);
        var events = service.view("alice").tasks().getFirst().activities();
        assertEquals(200, events.size());
        assertTrue(
                events.stream()
                        .allMatch(
                                e ->
                                        "RUN_FAILED".equals(e.action())
                                                && "PLANNING".equals(e.role())
                                                && e.revision() == null));
        assertEquals("ACTIVE", saved.getStatus());
    }

    @Test
    void legacyJsonWithoutActivitiesLoadsAndNewActionsPersistWithoutInventingHistory()
            throws Exception {
        create("조사");
        var mapper = new ObjectMapper().findAndRegisterModules();
        var json =
                (com.fasterxml.jackson.databind.node.ObjectNode)
                        mapper.readTree(saved.getPayload());
        json.remove("activities");
        saved.setPayload(mapper.writeValueAsString(json));
        assertTrue(service.view("alice").tasks().getFirst().activities().isEmpty());
        var result = act("RUN", null);
        assertEquals(1, result.activities().size());
        assertEquals("RUN", result.activities().getFirst().action());
        var prompt = ArgumentCaptor.forClass(String.class);
        verify(ai).analyze(prompt.capture(), eq(false));
        assertTrue(prompt.getValue().contains("## 핵심 요약"));
        assertTrue(prompt.getValue().contains("최대 3개"));
        assertTrue(prompt.getValue().contains("선택안 1 |"));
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
    void replanPreservesAssignmentAndPreviousPlanningWithoutCallingAi() {
        create("웹 구현");
        act("RUN", null);
        act("RUN", null);
        clearInvocations(ai, quota);
        var replan = act("REWORK", "기능을 더 단순하게");
        assertEquals("ACTIVE", replan.status());
        assertEquals(
                List.of("PLANNING", "DESIGN", "DEVELOPMENT", "VERIFICATION"),
                replan.steps().stream().map(Step::role).toList());
        assertTrue(replan.steps().stream().allMatch(s -> s.report().isEmpty()));
        assertEquals("Analysis only", replan.history().getLast().steps().getFirst().report());
        verifyNoInteractions(ai);
        verify(quota, never()).reserve(anyString());
        assertThrows(ResponseStatusException.class, () -> act("REWORK", "중복"));
        act("RUN", null);
        var prompt = ArgumentCaptor.forClass(String.class);
        verify(ai).analyze(prompt.capture(), eq(false));
        assertTrue(prompt.getValue().contains("직전 역할 보고서 원문 [mock]:\nAnalysis only"));
        assertTrue(prompt.getValue().contains("기능을 더 단순하게"));
        assertTrue(prompt.getValue().contains("선택안 1 |"));
    }

    @Test
    void selectionKeepsPlanningAndPassesChoiceToFollowingRolesAndReplanning() {
        create("시장 조사");
        act("RUN", null);
        act("RUN", null);
        clearInvocations(ai, quota);
        var selected = act("DECIDE", "선택안 2로 진행");
        assertEquals("ACTIVE", selected.status());
        assertEquals("Analysis only", selected.steps().getFirst().report());
        assertEquals("", selected.steps().getLast().report());
        verifyNoInteractions(ai);
        verify(quota, never()).reserve(anyString());
        assertThrows(ResponseStatusException.class, () -> act("DECIDE", "선택안 2로 진행"));
        act("RUN", null);
        var prompts = ArgumentCaptor.forClass(String.class);
        verify(ai).analyze(prompts.capture(), eq(false));
        assertTrue(prompts.getValue().contains("PLANNING: [방향 확정] 선택안 2로 진행"));
        clearInvocations(ai);
        act("REWORK", "선택안 2의 비용을 줄여주세요");
        act("RUN", null);
        verify(ai).analyze(prompts.capture(), eq(false));
        assertTrue(prompts.getValue().contains("직전 대표 지시·선택 내용: PLANNING: [방향 확정] 선택안 2로 진행"));
        assertEquals(2, service.view("alice").tasks().getFirst().history().size());
    }

    @Test
    void developmentReworkRetainsEarlierReportsAndCodexHistoryAndFinalDecisionStaysReview() {
        create("웹 구현");
        act("RUN", null);
        act("DECIDE", "기획 유지");
        act("RUN", null);
        act("CODEX_RESULT", "실제 Codex 작업 기록");
        var task =
                service.action(
                                "alice",
                                1L,
                                new Action("REWORK", saved.getVersion(), "개발 다시 확인", "DEVELOPMENT"))
                        .tasks()
                        .getFirst();
        assertEquals("Analysis only", task.steps().get(0).report());
        assertEquals("Analysis only", task.steps().get(1).report());
        assertEquals("", task.steps().get(2).report());
        assertTrue(task.revisionBrief().contains("기획 유지"));
        assertEquals("CODEX_USER_SUBMITTED", task.history().getLast().steps().get(2).provider());
        clearInvocations(ai);
        act("RUN", null);
        var prompt = ArgumentCaptor.forClass(String.class);
        verify(ai).analyze(prompt.capture(), eq(false));
        assertTrue(prompt.getValue().contains("실제 Codex 작업 기록"));
        act("RUN", null);
        var decided =
                service.action(
                                "alice",
                                1L,
                                new Action(
                                        "DECIDE", saved.getVersion(), "검증 결과 수용", "VERIFICATION"))
                        .tasks()
                        .getFirst();
        assertEquals("REVIEW", decided.status());
        assertTrue(decided.steps().stream().allMatch(s -> !s.report().isBlank()));
    }

    @Test
    void planningRepliesRejectMissingReportInvalidTextStaleVersionAndFinishedTasks() {
        create("연구");
        assertThrows(ResponseStatusException.class, () -> act("DECIDE", "선택"));
        act("RUN", null);
        for (String action : List.of("REWORK", "DECIDE")) {
            assertThrows(ResponseStatusException.class, () -> act(action, " "));
            assertThrows(ResponseStatusException.class, () -> act(action, "x".repeat(3001)));
            assertThrows(
                    ResponseStatusException.class,
                    () -> service.action("bob", 1L, new Action(action, saved.getVersion(), "선택")));
            assertThrows(
                    ResponseStatusException.class,
                    () -> service.action("alice", 1L, new Action(action, 0L, "선택")));
        }
        act("RUN", null);
        act("APPROVE", null);
        assertThrows(ResponseStatusException.class, () -> act("REWORK", "수정"));
        assertThrows(ResponseStatusException.class, () -> act("DECIDE", "선택"));
        saved.setStatus("CANCELED");
        assertThrows(ResponseStatusException.class, () -> act("REWORK", "수정"));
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
