package com.hyunchang.webapp.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyunchang.webapp.dto.CompanyDeliveryDtos.*;
import com.hyunchang.webapp.entity.*;
import com.hyunchang.webapp.repository.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;

class CompanyDeliveryServiceTest {
    CompanyTaskRepository tasks = mock(CompanyTaskRepository.class);
    CompanyDeliveryRepository deliveries = mock(CompanyDeliveryRepository.class);
    CompanyDeliveryService service =
            new CompanyDeliveryService(
                    tasks, deliveries, new ObjectMapper().findAndRegisterModules());
    CompanyTask task;
    CompanyDelivery delivery;

    @BeforeEach
    void setup() {
        task = new CompanyTask();
        task.setId(1L);
        task.setOwnerId("alice");
        task.setVersion(3);
        task.setStatus("APPROVED");
        task.setTitle("지속적인 수익 창출을 위한 신규 웹서비스 사업 발굴 및 개발 기획");
        task.setBrief("Approved brief");
        task.setPayload(
                "{\"revisionBrief\":\"개발자 이력서 첨삭 및 코드 리뷰 직거래\",\"steps\":[{\"report\":\"approved evidence\"}],\"directions\":{\"PLANNING\":\"개발자 이력서 첨삭 및 코드 리뷰 직거래\"}}");
        when(tasks.lockOwned(1L, "alice")).thenReturn(Optional.of(task));
        when(tasks.findById(1L)).thenReturn(Optional.of(task));
        when(deliveries.saveAndFlush(any()))
                .thenAnswer(
                        i -> {
                            delivery = i.getArgument(0);
                            return delivery;
                        });
        when(deliveries.lockOwned(1L, "alice")).thenAnswer(i -> Optional.ofNullable(delivery));
        when(deliveries.existsById(1L)).thenAnswer(i -> delivery != null);
        when(deliveries.lockQueued(eq("alice"), any()))
                .thenAnswer(
                        i ->
                                delivery != null && "QUEUED".equals(delivery.getStatus())
                                        ? List.of(delivery)
                                        : List.of());
    }

    void approve() {
        service.approve("alice", 1L, new Approval(3L, "review-market", true));
    }

    Progress progress(String state, String sha, String url, String health, String tests) {
        return new Progress(delivery.getLease(), state, sha, url, "evidence", health, tests);
    }

    @Test
    void approvalRequiresOwnerVersionApprovedStatusAndExplicitConsent() {
        assertThrows(
                ResponseStatusException.class,
                () -> service.approve("bob", 1L, new Approval(3L, "review-market", true)));
        assertThrows(
                ResponseStatusException.class,
                () -> service.approve("alice", 1L, new Approval(2L, "review-market", true)));
        assertThrows(
                ResponseStatusException.class,
                () -> service.approve("alice", 1L, new Approval(3L, "review-market", false)));
        task.setStatus("REVIEW");
        assertThrows(ResponseStatusException.class, this::approve);
        verifyNoInteractions(deliveries);
    }

    @Test
    void snapshotIsFrozenAndDuplicateApprovalRejected() {
        approve();
        assertTrue(delivery.getBrief().contains("approved evidence"));
        assertTrue(delivery.getBrief().contains("개발자 이력서 첨삭 및 코드 리뷰 직거래"));
        task.setBrief("changed");
        assertTrue(delivery.getBrief().startsWith("Approved brief"));
        assertThrows(ResponseStatusException.class, this::approve);
        verify(tasks).saveAndFlush(task);
    }

    @Test
    void claimIsOnceAndBoundToOwner() {
        approve();
        var claim = service.claim("alice");
        assertNotNull(claim.lease());
        assertEquals("BUILDING", delivery.getStatus());
        assertNull(service.claim("alice"));
        assertNull(service.claim("bob"));
    }

    @Test
    void wrongLeaseOwnerAndSkippedStageCannotPublish() {
        approve();
        service.claim("alice");
        assertThrows(
                ResponseStatusException.class,
                () -> service.progress("bob", 1L, progress("TESTING", null, null, null, null)));
        assertThrows(
                ResponseStatusException.class,
                () ->
                        service.progress(
                                "alice",
                                1L,
                                new Progress("wrong", "TESTING", null, null, null, null, null)));
        assertThrows(
                ResponseStatusException.class,
                () ->
                        service.progress(
                                "alice",
                                1L,
                                progress(
                                        "LIVE",
                                        "abcdef123",
                                        "https://example.test",
                                        "OK",
                                        "passed")));
        assertEquals("BUILDING", delivery.getStatus());
    }

    @Test
    void deploymentNeedsEvidenceAndLiveNeedsHttpsAndHealth() {
        approve();
        service.claim("alice");
        service.progress("alice", 1L, progress("TESTING", null, null, null, null));
        assertThrows(
                ResponseStatusException.class,
                () -> service.progress("alice", 1L, progress("DEPLOYING", null, null, null, null)));
        service.progress(
                "alice", 1L, progress("DEPLOYING", "abcdef123", null, null, "unit checks passed"));
        assertThrows(
                ResponseStatusException.class,
                () ->
                        service.progress(
                                "alice",
                                1L,
                                progress("LIVE", null, "http://example.test", "OK", null)));
        assertThrows(
                ResponseStatusException.class,
                () ->
                        service.progress(
                                "alice",
                                1L,
                                progress("LIVE", null, "https://example.test", null, null)));
        var live =
                service.progress(
                        "alice", 1L, progress("LIVE", null, "https://example.test", "OK", null));
        assertNull(live.revenueKrw());
        assertNotNull(live.checkedAt());
        assertEquals(5, live.history().size());
        var monitored =
                service.progress("alice", 1L, progress("LIVE", null, null, "ROLLED_BACK", null));
        assertEquals("ROLLED_BACK", monitored.health());
        assertEquals("https://example.test", monitored.siteUrl());
    }

    @Test
    void failedJobIsTerminalAndNotAutomaticallyReclaimed() {
        approve();
        service.claim("alice");
        service.progress("alice", 1L, progress("FAILED", null, null, null, null));
        assertNull(service.claim("alice"));
        assertThrows(
                ResponseStatusException.class,
                () -> service.progress("alice", 1L, progress("BUILDING", null, null, null, null)));
    }

    @Test
    void testingMayReturnToBuildingButCannotJumpToLive() {
        approve();
        service.claim("alice");
        service.progress("alice", 1L, progress("TESTING", null, null, null, null));
        service.progress("alice", 1L, progress("BUILDING", null, null, null, null));
        assertEquals("BUILDING", delivery.getStatus());
    }

    @Test
    void missingDeliveryIsUnknownAndOtherOwnersCannotRead() {
        assertEquals("NONE", service.view("alice", 1L).status());
        assertThrows(ResponseStatusException.class, () -> service.view("bob", 1L));
    }

    @Test
    void recommendationAloneDoesNotAuthorizeTheTarget() {
        task.setPayload("{\"steps\":[{\"report\":\"개발자 이력서 첨삭 및 코드 리뷰 직거래\"}]}");
        assertThrows(ResponseStatusException.class, this::approve);
        verify(deliveries, never()).saveAndFlush(any());
    }

    @Test
    void revenueRemainsUnknownUntilReportedAndRejectsNegative() {
        approve();
        service.claim("alice");
        assertThrows(
                ResponseStatusException.class,
                () ->
                        service.progress(
                                "alice",
                                1L,
                                new Progress(
                                        delivery.getLease(),
                                        "TESTING",
                                        null,
                                        null,
                                        null,
                                        null,
                                        null,
                                        -1L)));
        assertNull(delivery.getRevenueKrw());
        var view =
                service.progress(
                        "alice",
                        1L,
                        new Progress(
                                delivery.getLease(), "TESTING", null, null, null, null, null, 0L));
        assertEquals(0L, view.revenueKrw());
        assertEquals(
                0L,
                service.progress("alice", 1L, progress("BUILDING", null, null, null, null))
                        .revenueKrw());
    }
}
