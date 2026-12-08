package com.hyunchang.webapp.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyunchang.webapp.dto.InvestmentPlanDtos.*;
import com.hyunchang.webapp.dto.KiwoomAccountOverviewResponse.Holding;
import com.hyunchang.webapp.entity.InvestmentProposal;
import com.hyunchang.webapp.repository.InvestmentProposalRepository;
import com.hyunchang.webapp.service.ai.AiProviderChain;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.web.server.ResponseStatusException;

class InvestmentProposalServiceTest {
    InvestmentPlanService plans;
    InvestmentProposalRepository repository;
    AiProviderChain ai;
    InvestmentProposalService service;
    InvestmentProposal saved;
    Instant now;

    BigDecimal n(String value) {
        return new BigDecimal(value);
    }

    Holding holding(String price) {
        return new Holding("TEST", "모의 종목", n("10"), n("80"), n(price), null, null, "USD");
    }

    Diagnosis diagnosis(String price, String cash, Instant at) {
        var h = holding(price);
        return new Diagnosis(
                "US",
                "USD",
                "OK",
                at,
                null,
                n(cash).add(h.quantity().multiply(h.currentPrice())),
                n(cash),
                List.of(h),
                "ESTIMATED_QUERY_TIME",
                List.of(),
                "UNVERIFIED",
                false,
                null,
                "UNKNOWN");
    }

    View view(String price, String deposits, boolean confirmed, Instant at) {
        var h = holding(price);
        return new View(
                true,
                new Plan(
                        1L,
                        "US",
                        "USD",
                        now.minusSeconds(60),
                        now.plusSeconds(31536000),
                        n("2000"),
                        List.of(h),
                        "OBSERVATION"),
                new Snapshot(
                        1L,
                        at,
                        at,
                        null,
                        n("1000").add(h.currentPrice().multiply(h.quantity())),
                        n("1000"),
                        List.of(h),
                        confirmed,
                        "ESTIMATED_QUERY_TIME"),
                new Metrics(
                        n(deposits),
                        n("0"),
                        n("0"),
                        null,
                        null,
                        null,
                        null,
                        "ESTIMATED_QUERY_TIME",
                        List.of()),
                List.of(),
                List.of(),
                new Readiness(false, "UNVERIFIED", List.of()));
    }

    void answer(String body) {
        when(ai.analyze(anyString(), eq(true)))
                .thenReturn(
                        new AiProviderChain.ChainResult(
                                true, "mock", "test", body, null, List.of()));
    }

    String model(String symbol, String weight) {
        return "{\"reason\":\"분산 검토\",\"counterargument\":\"추가 시장 자료 없으므로 재검토 필요\",\"targets\":[{\"symbol\":\""
                + symbol
                + "\",\"weightPercent\":"
                + weight
                + ",\"reason\":\"보유 비중 근거\"}]}";
    }

    @BeforeEach
    void setup() {
        now = Instant.now();
        plans = mock(InvestmentPlanService.class);
        repository = mock(InvestmentProposalRepository.class);
        ai = mock(AiProviderChain.class);
        service =
                new InvestmentProposalService(
                        plans, repository, ai, new ObjectMapper().findAndRegisterModules());
        when(plans.view("alice", "US")).thenReturn(view("100", "0", true, now));
        when(plans.diagnosis("US")).thenReturn(diagnosis("100", "1000", now));
        when(repository.findTop20ByOwnerIdAndMarketOrderByIdDesc(anyString(), anyString()))
                .thenReturn(List.of());
        when(repository.saveAndFlush(any()))
                .thenAnswer(
                        i -> {
                            saved = i.getArgument(0);
                            saved.setId(7L);
                            return saved;
                        });
        answer(model("TEST", "25"));
    }

    void generate() {
        service.generate("alice", "US", "GENERATE_AI_OBSERVATION");
        when(repository.findByIdAndOwnerIdAndMarket(7L, "alice", "US"))
                .thenReturn(Optional.of(saved));
    }

    Diagnosis unavailableBrokerData() {
        var valid = diagnosis("100", "1000", now);
        return new Diagnosis(
                valid.market(),
                valid.currency(),
                valid.status(),
                valid.queriedAt(),
                now.minusSeconds(3600),
                valid.observedEquity(),
                valid.cash(),
                valid.holdings(),
                "UNAVAILABLE",
                List.of("BROKER_DATA_STALE"),
                valid.engineState(),
                false,
                valid.orderableCash(),
                valid.pendingOrdersStatus());
    }

    @Test
    void freshQueryCannotGenerateFromUnavailableBrokerData() {
        when(plans.diagnosis("US")).thenReturn(unavailableBrokerData());
        assertThrows(
                ResponseStatusException.class,
                () -> service.generate("alice", "US", "GENERATE_AI_OBSERVATION"));
        verifyNoInteractions(ai);
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void freshQueryCannotApproveFromUnavailableBrokerData() {
        generate();
        clearInvocations(repository, ai);
        when(plans.diagnosis("US")).thenReturn(unavailableBrokerData());
        assertThrows(
                ResponseStatusException.class,
                () -> service.approve("alice", "US", 7L, "START_PAPER_OBSERVATION"));
        assertEquals("PROPOSED", saved.getStatus());
        assertNull(saved.getObservationKey());
        verify(repository, never()).saveAndFlush(any());
        verifyNoInteractions(ai);
    }

    @Test
    void proposalReadsFollowPlanLockForGenerationAndApproval() {
        generate();
        var generationOrder = inOrder(plans, repository, ai);
        generationOrder.verify(plans).lockForProposal("alice", "US");
        generationOrder.verify(plans).view("alice", "US");
        generationOrder.verify(repository).findTop20ByOwnerIdAndMarketOrderByIdDesc("alice", "US");
        generationOrder.verify(ai).analyze(anyString(), eq(true));
        clearInvocations(plans, repository);
        service.approve("alice", "US", 7L, "START_PAPER_OBSERVATION");
        var approvalOrder = inOrder(plans, repository);
        approvalOrder.verify(plans).lockForProposal("alice", "US");
        approvalOrder.verify(plans).view("alice", "US");
        approvalOrder.verify(repository).findByIdAndOwnerIdAndMarket(7L, "alice", "US");
    }

    @Test
    void recentSuccessfulGenerationIsRejectedBeforeAnotherAiCall() {
        generate();
        when(repository.findTop20ByOwnerIdAndMarketOrderByIdDesc("alice", "US"))
                .thenReturn(List.of(saved));
        clearInvocations(ai, repository);
        var failure =
                assertThrows(
                        ResponseStatusException.class,
                        () -> service.generate("alice", "US", "GENERATE_AI_OBSERVATION"));
        assertEquals(429, failure.getStatusCode().value());
        verifyNoInteractions(ai);
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void generatesValidatedPaperAllocationWithoutSendingAbsoluteMoneyOrAccountIdentity() {
        var r = service.generate("alice", "US", "GENERATE_AI_OBSERVATION");
        assertEquals("PROPOSED", r.status());
        assertFalse(r.automationEligible());
        assertEquals("SELL", r.items().getFirst().action());
        assertEquals(0, n("5").compareTo(r.items().getFirst().quantity()));
        assertEquals(0, n("1498.75").compareTo(r.cashAfter()));
        var prompt = ArgumentCaptor.forClass(String.class);
        verify(ai).analyze(prompt.capture(), eq(true));
        assertFalse(prompt.getValue().contains("alice"));
        assertFalse(prompt.getValue().contains("2000"));
        assertFalse(prompt.getValue().contains("1000"));
        assertEquals("UNAVAILABLE", r.simulation().status());
    }

    @Test
    void cannotGenerateWithoutExplicitConsentOrConfirmedFlows() {
        assertThrows(ResponseStatusException.class, () -> service.generate("alice", "US", ""));
        when(plans.view("alice", "US")).thenReturn(view("100", "0", false, now));
        assertThrows(
                ResponseStatusException.class,
                () -> service.generate("alice", "US", "GENERATE_AI_OBSERVATION"));
        verifyNoInteractions(ai);
    }

    @Test
    void failsClosedForMissingPriceAndStaleSnapshot() {
        when(plans.diagnosis("US")).thenReturn(diagnosis("100", "1000", now.minusSeconds(100)));
        assertThrows(
                ResponseStatusException.class,
                () -> service.generate("alice", "US", "GENERATE_AI_OBSERVATION"));
        verifyNoInteractions(ai);
        when(plans.diagnosis("US")).thenReturn(diagnosis("0", "1000", now));
        assertThrows(
                ResponseStatusException.class,
                () -> service.generate("alice", "US", "GENERATE_AI_OBSERVATION"));
    }

    @Test
    void rejectsInventedSymbolsOverallocationAndMissingEvidence() {
        for (var body :
                List.of(
                        model("FAKE", "25"),
                        model("TEST", "101"),
                        model("TEST", "-1"),
                        "{\"targets\":[]}",
                        model("TEST", "25") + " trailing")) {
            answer(body);
            assertThrows(
                    ResponseStatusException.class,
                    () -> service.generate("alice", "US", "GENERATE_AI_OBSERVATION"));
        }
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void providerFailureCannotBecomeAnApprovedOrFakeAiProposal() {
        when(ai.analyze(anyString(), eq(true)))
                .thenReturn(
                        new AiProviderChain.ChainResult(false, null, null, null, null, List.of()));
        var error =
                assertThrows(
                        ResponseStatusException.class,
                        () -> service.generate("alice", "US", "GENERATE_AI_OBSERVATION"));
        assertEquals(503, error.getStatusCode().value());
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void paperBuysAreCappedIncludingCostsAndCannotSpendNegativeCash() {
        answer(model("TEST", "100"));
        var r = service.generate("alice", "US", "GENERATE_AI_OBSERVATION");
        assertEquals("BUY", r.items().getFirst().action());
        assertEquals(0, n("9").compareTo(r.items().getFirst().quantity()));
        assertTrue(r.cashAfter().signum() >= 0);
    }

    @Test
    void approvalRechecksHoldingsAndCashAndDoesNotUseClientPrices() {
        generate();
        when(plans.diagnosis("US")).thenReturn(diagnosis("100", "1001", now));
        assertThrows(
                ResponseStatusException.class,
                () -> service.approve("alice", "US", 7L, "START_PAPER_OBSERVATION"));
        when(plans.diagnosis("US")).thenReturn(diagnosis("102", "1000", now));
        assertThrows(
                ResponseStatusException.class,
                () -> service.approve("alice", "US", 7L, "START_PAPER_OBSERVATION"));
        assertEquals("PROPOSED", saved.getStatus());
    }

    @Test
    void expiredOrAnotherUsersProposalCannotBeApproved() {
        generate();
        saved.setExpiresAt(now.minusSeconds(1));
        assertThrows(
                ResponseStatusException.class,
                () -> service.approve("alice", "US", 7L, "START_PAPER_OBSERVATION"));
        when(plans.view("bob", "US")).thenReturn(view("100", "0", true, now));
        var error =
                assertThrows(
                        ResponseStatusException.class,
                        () -> service.approve("bob", "US", 7L, "START_PAPER_OBSERVATION"));
        assertEquals(404, error.getStatusCode().value());
    }

    @Test
    void approvalIsPaperOnlyIdempotentAndCannotReplaceActiveObservation() {
        generate();
        var r = service.approve("alice", "US", 7L, "START_PAPER_OBSERVATION");
        assertEquals("OBSERVING", r.status());
        assertEquals("alice:US", saved.getObservationKey());
        assertFalse(r.automationEligible());
        assertEquals(
                "OBSERVING",
                service.approve("alice", "US", 7L, "START_PAPER_OBSERVATION").status());
        assertThrows(ResponseStatusException.class, () -> service.reject("alice", "US", 7L));
    }

    @Test
    void anExistingActiveObservationPreventsReplacement() {
        generate();
        when(repository.existsByOwnerIdAndMarketAndStatus("alice", "US", "OBSERVING"))
                .thenReturn(true);
        assertThrows(
                ResponseStatusException.class,
                () -> service.approve("alice", "US", 7L, "START_PAPER_OBSERVATION"));
    }

    @Test
    void comparisonUsesSameNewCashAndDoesNotInventCashAdjustedReturn() {
        generate();
        service.approve("alice", "US", 7L, "START_PAPER_OBSERVATION");
        when(repository.findTop20ByOwnerIdAndMarketOrderByIdDesc("alice", "US"))
                .thenReturn(List.of(saved));
        when(plans.view("alice", "US"))
                .thenReturn(view("110", "500", true, Instant.now().plusSeconds(1)));
        var sim = service.list("alice", "US").getFirst().simulation();
        assertEquals("ESTIMATED_PAPER", sim.status());
        assertNull(sim.returnPercent());
        assertEquals(0, n("2548.75").compareTo(sim.equity()));
        assertEquals(0, n("2600").compareTo(sim.benchmarkEquity()));
        assertEquals(0, n("-51.25").compareTo(sim.excessPnl()));
    }

    @Test
    void ledgerChangesAfterLastObservationBlockGenerationAndComparison() {
        generate();
        service.approve("alice", "US", 7L, "START_PAPER_OBSERVATION");
        when(repository.findTop20ByOwnerIdAndMarketOrderByIdDesc("alice", "US"))
                .thenReturn(List.of(saved));
        var v = view("110", "0", true, Instant.now().plusSeconds(1));
        var invalid =
                new View(
                        true,
                        v.plan(),
                        v.latest(),
                        new Metrics(
                                n("0"),
                                n("0"),
                                null,
                                null,
                                null,
                                null,
                                null,
                                "UNVERIFIED",
                                List.of("OBSERVATION_REQUIRED_AFTER_LEDGER_ENTRY")),
                        List.of(),
                        List.of(),
                        v.readiness());
        when(plans.view("alice", "US")).thenReturn(invalid);
        assertEquals("UNAVAILABLE", service.list("alice", "US").getFirst().simulation().status());
        assertThrows(
                ResponseStatusException.class,
                () -> service.generate("alice", "US", "GENERATE_AI_OBSERVATION"));
    }

    @Test
    void lateBackdatedDepositsDoNotInflateAnExistingPaperPortfolio() {
        generate();
        service.approve("alice", "US", 7L, "START_PAPER_OBSERVATION");
        var v = view("110", "500", true, Instant.now().plusSeconds(1));
        var late =
                new Entry(
                        9L,
                        "late",
                        "DEPOSIT",
                        n("500"),
                        now.minusSeconds(1),
                        n("1500"),
                        n("2000"),
                        "확인",
                        Instant.now());
        when(plans.view("alice", "US"))
                .thenReturn(
                        new View(
                                true,
                                v.plan(),
                                v.latest(),
                                v.metrics(),
                                List.of(),
                                List.of(late),
                                v.readiness()));
        when(repository.findTop20ByOwnerIdAndMarketOrderByIdDesc("alice", "US"))
                .thenReturn(List.of(saved));
        assertEquals("UNAVAILABLE", service.list("alice", "US").getFirst().simulation().status());
    }

    @Test
    void activeObservationRemainsVisibleOutsideLatestTwentyProposals() {
        generate();
        service.approve("alice", "US", 7L, "START_PAPER_OBSERVATION");
        when(repository.findTop20ByOwnerIdAndMarketOrderByIdDesc("alice", "US"))
                .thenReturn(List.of());
        when(repository.findFirstByOwnerIdAndMarketAndStatus("alice", "US", "OBSERVING"))
                .thenReturn(Optional.of(saved));
        assertEquals(7L, service.list("alice", "US").getFirst().id());
    }
}
