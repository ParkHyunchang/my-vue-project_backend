package com.hyunchang.webapp.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyunchang.webapp.dto.CompanyBuildDtos.*;
import com.hyunchang.webapp.entity.*;
import com.hyunchang.webapp.repository.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;

class CompanyBuildStoreTest {
    CompanyTaskRepository tasks = mock(CompanyTaskRepository.class);
    CompanyBuildRepository builds = mock(CompanyBuildRepository.class);
    CompanyBuildStore store =
            new CompanyBuildStore(
                    builds, tasks, new ObjectMapper().findAndRegisterModules(), true, "alice");
    CompanyTask task;
    CompanyBuild row;

    @BeforeEach
    void setup() {
        task = new CompanyTask();
        task.setId(1L);
        task.setOwnerId("alice");
        task.setVersion(4);
        task.setStatus("APPROVED");
        task.setTitle("calculator");
        task.setBrief("Approved calculator");
        task.setPayload(
                "{\"steps\":[{\"report\":\"approved report\"}],\"directions\":{\"PLANNING\":\"selected choice\"}}");
        when(tasks.findById(1L)).thenReturn(Optional.of(task));
        when(tasks.lockOwned(1L, "alice")).thenReturn(Optional.of(task));
        when(builds.existsById(1L)).thenAnswer(i -> row != null);
        when(builds.saveAndFlush(any()))
                .thenAnswer(
                        i -> {
                            row = i.getArgument(0);
                            row.setVersion(row.getVersion() + 1);
                            return row;
                        });
        when(builds.lockOwned(1L, "alice")).thenAnswer(i -> Optional.ofNullable(row));
        when(builds.findByTaskIdAndOwnerId(1L, "alice")).thenAnswer(i -> Optional.ofNullable(row));
        when(builds.lockQueued(eq("alice"), any()))
                .thenAnswer(
                        i ->
                                row != null
                                                && Set.of("QUEUED", "REPAIRING")
                                                        .contains(row.getStatus())
                                        ? List.of(row)
                                        : List.of());
    }

    Action action(String name) {
        return new Action(
                name,
                "START".equals(name) ? 4L : row.getVersion(),
                "tools",
                true,
                "additional requirement");
    }

    void start() {
        store.action("alice", 1L, action("START"));
    }

    Job deploy() {
        start();
        var j = store.claim();
        assertTrue(store.testing(j, "source"));
        assertTrue(
                store.artifact(
                        j, "title", "<html>safe compiled artifact</html>", "2 cases passed"));
        return j;
    }

    Result result(String status) {
        return new Result(row.getSha256(), status, "OK".equals(status) ? "PASS" : "FUNCTION");
    }

    @Test
    void approvalRequiresOwnerVersionStatusAndConsent() {
        assertThrows(
                ResponseStatusException.class,
                () -> store.action("bob", 1L, new Action("START", 4L, "apps", true, null)));
        assertThrows(
                ResponseStatusException.class,
                () -> store.action("alice", 1L, new Action("START", 3L, "apps", true, null)));
        assertThrows(
                ResponseStatusException.class,
                () -> store.action("alice", 1L, new Action("START", 4L, "apps", false, null)));
        task.setStatus("REVIEW");
        assertThrows(ResponseStatusException.class, this::start);
        verifyNoInteractions(builds);
    }

    @Test
    void disabledAndWrongConfiguredOwnerCannotStart() {
        var disabled = new CompanyBuildStore(builds, tasks, new ObjectMapper(), false, "alice");
        assertFalse(disabled.view("alice", 1L).enabled());
        assertThrows(
                ResponseStatusException.class, () -> disabled.action("alice", 1L, action("START")));
        var other = new CompanyBuildStore(builds, tasks, new ObjectMapper(), true, "bob");
        assertThrows(
                ResponseStatusException.class, () -> other.action("alice", 1L, action("START")));
        verify(builds, never()).saveAndFlush(any());
    }

    @Test
    void snapshotAndDuplicateProtection() {
        start();
        assertTrue(row.getBrief().contains("approved report"));
        assertTrue(row.getBrief().contains("selected choice"));
        assertThrows(ResponseStatusException.class, this::start);
        assertEquals("QUEUED", row.getStatus());
    }

    @Test
    void stopRevokesInFlightResponsesAndRequiresFreshBuildVersion() {
        start();
        var j = store.claim();
        assertThrows(
                ResponseStatusException.class,
                () -> store.action("alice", 1L, new Action("STOP", 0L, "tools", true, null)));
        store.action("alice", 1L, action("STOP"));
        assertFalse(store.testing(j, "late source"));
        assertFalse(store.artifact(j, "title", "html", "passed"));
        assertEquals("STOPPED", row.getStatus());
    }

    @Test
    void onlyOneCompilationRepairThenExplicitRetry() {
        start();
        var j = store.claim();
        store.failure(j, true);
        assertEquals("REPAIRING", row.getStatus());
        var retry = store.claim();
        assertNotEquals(j.lease(), retry.lease());
        store.failure(retry, true);
        assertEquals("FAILED", row.getStatus());
        assertNull(store.claim());
        store.action("alice", 1L, action("RETRY"));
        assertEquals(0, row.getCompilationRepairs());
        assertEquals("QUEUED", row.getStatus());
    }

    @Test
    void deploymentRequiresMatchingGenerationAndNoStopResurrection() {
        deploy();
        String sha = row.getSha256();
        assertEquals(64, sha.length());
        assertThrows(
                ResponseStatusException.class,
                () -> store.result("alice", 1L, new Result("0".repeat(64), "OK", "PASS")));
        store.result("alice", 1L, result("OK"));
        assertEquals("LIVE", row.getStatus());
        store.action("alice", 1L, action("STOP"));
        store.result("alice", 1L, new Result(sha, "OK", "PASS"));
        assertEquals("STOPPED", row.getStatus());
    }

    @Test
    void operatingRepairOnceAndRepeatedErrorStops() {
        deploy();
        store.result("alice", 1L, result("OK"));
        store.result("alice", 1L, result("ERROR"));
        assertEquals("REPAIRING", row.getStatus());
        var j = store.claim();
        store.testing(j, "repaired source");
        store.artifact(j, "title", "<html>fixed</html>", "2 cases passed");
        store.result("alice", 1L, result("OK"));
        store.result("alice", 1L, result("ROLLED_BACK"));
        assertEquals("FAILED", row.getStatus());
        assertNull(store.claim());
    }

    @Test
    void updateKeepsPreviousArtifactUntilNewGenerationAndChangesHash() {
        deploy();
        store.result("alice", 1L, result("OK"));
        String html = row.getHtml(), sha = row.getSha256();
        store.action("alice", 1L, action("UPDATE"));
        assertEquals(html, row.getHtml());
        var j = store.claim();
        store.testing(j, "source");
        store.artifact(j, "title", "<html>safe compiled artifact</html>", "2 cases passed");
        assertNotEquals(sha, row.getSha256());
        assertThrows(
                ResponseStatusException.class,
                () -> store.result("alice", 1L, new Result(sha, "OK", "PASS")));
    }

    @Test
    void expiredAttemptIsFailedWithoutReplay() {
        start();
        store.claim();
        row.setUpdatedAt(Instant.EPOCH);
        when(builds.lockExpired(eq("alice"), any())).thenReturn(List.of(row));
        store.recoverExpired();
        assertEquals("FAILED", row.getStatus());
        assertNull(row.getLease());
    }

    @Test
    void ownerBoundaryAndUnknownState() {
        assertEquals("NONE", store.view("alice", 1L).status());
        assertThrows(ResponseStatusException.class, () -> store.view("bob", 1L));
        assertThrows(ResponseStatusException.class, () -> store.manifests("bob"));
    }

    @Test
    void retryWithoutNewInstructionPreservesApprovedDevelopmentRequest() {
        start();
        var job = store.claim();
        store.failure(job, false);
        store.action("alice", 1L, new Action("RETRY", row.getVersion(), "tools", true, ""));
        assertEquals("additional requirement", row.getInstruction());
        assertTrue(store.claim().brief().contains("additional requirement"));
    }

    @Test
    void transportFailureRetriesSameArtifactWithoutModelAndThenFails() {
        deploy();
        String sha = row.getSha256();
        store.result("alice", 1L, new Result(sha, "ERROR", "HTTP"));
        assertEquals("DEPLOYING", row.getStatus());
        assertNull(store.claim());
        store.result("alice", 1L, new Result(sha, "ERROR", "STORAGE"));
        assertEquals("FAILED", row.getStatus());
        assertNull(store.claim());
        assertEquals(0, row.getOperationalRepairs());
    }

    @Test
    void publicManifestTitleIsCompilerTitleAndRawErrorsAreNotPersisted() {
        var j = deploy();
        assertEquals("title", row.getTitle());
        store.result("alice", 1L, result("ERROR"));
        var repair = store.claim();
        store.compilerFailure(repair, "sensitive arbitrary upstream details");
        assertFalse(row.getSummary().contains("sensitive"));
        assertTrue(row.getSummary().contains("지원된 모델 구조"));
        assertNotNull(j);
    }
}
