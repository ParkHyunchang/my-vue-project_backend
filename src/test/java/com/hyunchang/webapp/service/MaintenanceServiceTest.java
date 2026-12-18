package com.hyunchang.webapp.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyunchang.webapp.dto.CompanyDtos;
import com.hyunchang.webapp.dto.MaintenanceDtos.*;
import com.hyunchang.webapp.entity.CompanyTask;
import com.hyunchang.webapp.repository.CompanyTaskRepository;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;

class MaintenanceServiceTest {
    CompanyTaskRepository repository = mock(CompanyTaskRepository.class);
    ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    MaintenanceService service = new MaintenanceService(repository, mapper);
    Map<Long, CompanyTask> records = new LinkedHashMap<>();

    @BeforeEach
    void setup() {
        when(repository.saveAndFlush(any()))
                .thenAnswer(
                        i -> {
                            CompanyTask t = i.getArgument(0);
                            if (t.getId() == null) t.setId((long) records.size() + 1);
                            else t.setVersion(t.getVersion() + 1);
                            records.put(t.getId(), t);
                            return t;
                        });
        when(repository.lockOwned(anyLong(), anyString()))
                .thenAnswer(
                        i -> {
                            var t = records.get(i.getArgument(0));
                            return t != null && t.getOwnerId().equals(i.getArgument(1))
                                    ? Optional.of(t)
                                    : Optional.empty();
                        });
        when(repository.findByOwnerIdOrderByCreatedAtDescIdDesc(anyString()))
                .thenAnswer(
                        i ->
                                records.values().stream()
                                        .filter(t -> t.getOwnerId().equals(i.getArgument(0)))
                                        .toList());
    }

    CompanyTask task(String owner, String provider, String report) throws Exception {
        var t = new CompanyTask();
        t.setId((long) records.size() + 1);
        t.setOwnerId(owner);
        t.setTitle("승인된 업무");
        t.setBrief("원본 요청");
        t.setStatus("APPROVED");
        t.setCreatedAt(Instant.now());
        t.setUpdatedAt(t.getCreatedAt());
        t.setPayload(
                mapper.writeValueAsString(
                        new CompanyDtos.Payload(
                                List.of(
                                        new CompanyDtos.Step(
                                                "DEVELOPMENT", "구체적인 개발 보고서", provider),
                                        new CompanyDtos.Step("VERIFICATION", report, "mock")),
                                "",
                                List.of(),
                                "")));
        records.put(t.getId(), t);
        return t;
    }

    @Test
    void oldApprovedDataScansWithoutChangingReportsOrStatusAndDoesNotDuplicate() throws Exception {
        var t = task("alice", "mock", "점검 항목 | 저장 실패 시 재시도 검증 필요");
        var before = mapper.readTree(t.getPayload());
        var updated = t.getUpdatedAt();
        assertNull(service.view("alice").tasks().getFirst().lastCheckedAt());
        var first = service.recheck("alice").tasks().getFirst();
        assertEquals(2, first.issues().size());
        var second = service.recheck("alice").tasks().getFirst();
        assertEquals(first.issues(), second.issues());
        assertEquals("APPROVED", t.getStatus());
        assertEquals(updated, t.getUpdatedAt());
        assertEquals(before.path("steps"), mapper.readTree(t.getPayload()).path("steps"));
    }

    @Test
    void resolvedEvidenceStaysResolvedButNewEvidenceCreatesAnOpenIssue() throws Exception {
        var t = task("alice", "CODEX_USER_SUBMITTED", "점검 항목 | 권한 경계 확인 필요");
        var item = service.recheck("alice").tasks().getFirst().issues().getFirst();
        service.action(
                "alice",
                t.getId(),
                item.id(),
                new Action("RESOLVE", t.getVersion(), "권한 회귀 테스트로 확인"));
        assertEquals(
                "RESOLVED",
                service.recheck("alice").tasks().getFirst().issues().getFirst().status());
        var json = mapper.readTree(t.getPayload());
        ((com.fasterxml.jackson.databind.node.ObjectNode) json.path("steps").get(1))
                .put("report", "점검 항목 | 권한 경계 확인 필요\n점검 항목 | 모바일 폼 미검증");
        t.setPayload(mapper.writeValueAsString(json));
        var result = service.recheck("alice").tasks().getFirst();
        assertEquals(2, result.issues().size());
        assertEquals(1, result.issues().stream().filter(i -> i.status().equals("OPEN")).count());
    }

    @Test
    void linkedFixIsCreatedOnceWithRepresentativeInstructionsAndOriginalEvidence()
            throws Exception {
        var t = task("alice", "mock", "점검 항목 | 저장 오류");
        var issue = service.recheck("alice").tasks().getFirst().issues().getFirst();
        var first =
                service.action(
                        "alice",
                        t.getId(),
                        issue.id(),
                        new Action("CREATE_FIX", t.getVersion(), "모바일 먼저 수정"));
        Long fixId = first.tasks().getFirst().issues().getFirst().fixTaskId();
        assertNotNull(fixId);
        var fix = records.get(fixId);
        assertEquals("alice", fix.getOwnerId());
        assertEquals("ACTIVE", fix.getStatus());
        assertTrue(fix.getBrief().contains("모바일 먼저 수정"));
        assertTrue(fix.getBrief().contains("구체적인 개발 보고서"));
        assertEquals(
                t.getId().longValue(),
                mapper.readTree(fix.getPayload())
                        .path("maintenance")
                        .path("sourceTaskId")
                        .asLong());
        service.action(
                "alice", t.getId(), issue.id(), new Action("CREATE_FIX", t.getVersion(), null));
        assertEquals(2, records.size());
        assertEquals("APPROVED", t.getStatus());
    }

    @Test
    void otherOwnersStaleVersionsAndBlankResolutionAreRejected() throws Exception {
        var t = task("alice", "mock", "확인 필요");
        var bob = task("bob", "mock", "확인 필요");
        String bobPayload = bob.getPayload();
        var item = service.recheck("alice").tasks().getFirst().issues().getFirst();
        assertEquals(bobPayload, bob.getPayload());
        assertTrue(service.view("unknown-owner").tasks().isEmpty());
        assertEquals(
                404,
                assertThrows(
                                ResponseStatusException.class,
                                () ->
                                        service.action(
                                                "bob",
                                                t.getId(),
                                                item.id(),
                                                new Action("RESOLVE", t.getVersion(), "done")))
                        .getStatusCode()
                        .value());
        assertEquals(
                409,
                assertThrows(
                                ResponseStatusException.class,
                                () ->
                                        service.action(
                                                "alice",
                                                t.getId(),
                                                item.id(),
                                                new Action("RESOLVE", t.getVersion() - 1, "done")))
                        .getStatusCode()
                        .value());
        assertEquals(
                400,
                assertThrows(
                                ResponseStatusException.class,
                                () ->
                                        service.action(
                                                "alice",
                                                t.getId(),
                                                item.id(),
                                                new Action("RESOLVE", t.getVersion(), " ")))
                        .getStatusCode()
                        .value());
    }

    @Test
    void actualDevelopmentEvidenceAndNoUnresolvedSignalsDoNotCreateIssues() throws Exception {
        task("alice", "CODEX_USER_SUBMITTED", "제공 자료 범위에서 중대한 모순을 찾지 못함\n미해결 문제 없음");
        assertTrue(service.recheck("alice").tasks().getFirst().issues().isEmpty());
    }
}
