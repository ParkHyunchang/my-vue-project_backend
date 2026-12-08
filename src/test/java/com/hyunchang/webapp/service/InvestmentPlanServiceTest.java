package com.hyunchang.webapp.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyunchang.webapp.dto.InvestmentPlanDtos.*;
import com.hyunchang.webapp.dto.KiwoomAccountOverviewResponse;
import com.hyunchang.webapp.dto.KiwoomAccountOverviewResponse.*;
import com.hyunchang.webapp.entity.*;
import com.hyunchang.webapp.repository.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.*;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.orm.jpa.*;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.web.server.ResponseStatusException;

class InvestmentPlanServiceTest {
    SessionFactory factory;
    InvestmentPlanService service;
    KiwoomAccountOverviewService overview = mock(KiwoomAccountOverviewService.class);
    Instant now;
    com.hyunchang.webapp.service.kiwoom.KiwoomAutoTradeState krState =
            mock(com.hyunchang.webapp.service.kiwoom.KiwoomAutoTradeState.class);
    com.hyunchang.webapp.service.kiwoom.KiwoomUsAutoTradeState usState =
            mock(com.hyunchang.webapp.service.kiwoom.KiwoomUsAutoTradeState.class);

    @BeforeEach
    void setup() {
        now = Instant.now().minusSeconds(1).truncatedTo(ChronoUnit.MILLIS);
        factory =
                new Configuration()
                        .addAnnotatedClass(InvestmentPlan.class)
                        .addAnnotatedClass(InvestmentPlanSnapshot.class)
                        .addAnnotatedClass(InvestmentPlanEntry.class)
                        .setProperty("hibernate.connection.driver_class", "org.h2.Driver")
                        .setProperty(
                                "hibernate.connection.url",
                                "jdbc:h2:mem:investment_" + UUID.randomUUID())
                        .setProperty("hibernate.connection.username", "sa")
                        .setProperty("hibernate.connection.password", "")
                        .setProperty("hibernate.hbm2ddl.auto", "create-drop")
                        .buildSessionFactory();
        var repos =
                new JpaRepositoryFactory(
                        SharedEntityManagerCreator.createSharedEntityManager(factory));
        var target =
                new InvestmentPlanService(
                        repos.getRepository(InvestmentPlanRepository.class),
                        repos.getRepository(InvestmentPlanSnapshotRepository.class),
                        repos.getRepository(InvestmentPlanEntryRepository.class),
                        overview,
                        new ObjectMapper().findAndRegisterModules(),
                        krState,
                        usState);
        var proxy = new ProxyFactory(target);
        proxy.addAdvice(
                new TransactionInterceptor(
                        new JpaTransactionManager(factory),
                        new AnnotationTransactionAttributeSource()));
        service = (InvestmentPlanService) proxy.getProxy();
        cash("100", now.minusSeconds(60));
    }

    @AfterEach
    void close() {
        factory.close();
    }

    BigDecimal n(String s) {
        return new BigDecimal(s);
    }

    void cash(String amount, Instant queried) {
        when(overview.overview())
                .thenReturn(
                        new KiwoomAccountOverviewResponse(
                                "KIWOOM",
                                queried,
                                List.of(
                                        new Market(
                                                "US",
                                                "OK",
                                                "USD",
                                                "KIWOOM_REST",
                                                queried,
                                                null,
                                                List.of(),
                                                n(amount),
                                                "display cash"),
                                        new Market(
                                                "KR",
                                                "OK",
                                                "KRW",
                                                "KIWOOM_REST",
                                                queried,
                                                null,
                                                List.of(),
                                                n("100000"),
                                                "display cash"))));
    }

    View start() {
        return service.start("owner-a", "US", new StartRequest("START_OBSERVATION_PLAN"));
    }

    EntryRequest deposit(String ref, String before, String amount, String after) {
        return new EntryRequest(
                ref,
                "DEPOSIT",
                n(amount),
                now.minusSeconds(30),
                n(before),
                n(after),
                "Test evidence");
    }

    @Test
    void proposalLockRequiresTransactionAndBlocksConcurrentLedgerMutation() throws Exception {
        start();
        assertThrows(
                org.springframework.transaction.IllegalTransactionStateException.class,
                () -> service.lockForProposal("owner-a", "US"));
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var writerStarted = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        var transaction =
                new org.springframework.transaction.support.TransactionTemplate(
                        new JpaTransactionManager(factory));
        try {
            var proposal =
                    executor.submit(
                            () ->
                                    transaction.executeWithoutResult(
                                            status -> {
                                                service.lockForProposal("owner-a", "US");
                                                locked.countDown();
                                                try {
                                                    if (!release.await(5, TimeUnit.SECONDS))
                                                        throw new AssertionError(
                                                                "Test release timeout");
                                                } catch (InterruptedException e) {
                                                    Thread.currentThread().interrupt();
                                                    throw new IllegalStateException(e);
                                                }
                                            }));
            assertTrue(locked.await(5, TimeUnit.SECONDS));
            var writer =
                    executor.submit(
                            () -> {
                                writerStarted.countDown();
                                return service.addEntry(
                                        "owner-a", "US", deposit("concurrent", "100", "50", "150"));
                            });
            assertTrue(writerStarted.await(5, TimeUnit.SECONDS));
            assertThrows(TimeoutException.class, () -> writer.get(150, TimeUnit.MILLISECONDS));
            release.countDown();
            proposal.get(5, TimeUnit.SECONDS);
            assertEquals(1, writer.get(5, TimeUnit.SECONDS).entries().size());
        } finally {
            release.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void ownerMarketAndBaselineRemainIsolatedAndPersisted() {
        var started = start();
        assertTrue(started.exists());
        assertNotNull(started.plan().id());
        assertEquals("USD", started.plan().currency());
        assertFalse(started.readiness().automationEligible());
        assertEquals("ESTIMATED_QUERY_TIME", started.metrics().status());
        assertFalse(service.view("owner-b", "US").exists());
        assertFalse(service.view("owner-a", "KR").exists());
        assertThrows(
                ResponseStatusException.class,
                () -> service.observe("owner-b", "US", new ObservationRequest(true)));
        assertThrows(ResponseStatusException.class, this::start);
        var persisted = service.view("owner-a", "US").plan();
        assertEquals(started.plan().id(), persisted.id());
        assertEquals(started.plan().market(), persisted.market());
        assertEquals(started.plan().currency(), persisted.currency());
        assertEquals(started.plan().startDate(), persisted.startDate());
        assertEquals(started.plan().endDate(), persisted.endDate());
        assertEquals(0, started.plan().baselineEquity().compareTo(persisted.baselineEquity()));
        assertEquals(started.plan().baselineHoldings(), persisted.baselineHoldings());
        assertEquals(started.plan().mode(), persisted.mode());
        assertNull(service.diagnosis("US").orderableCash());
        assertEquals("UNKNOWN", service.diagnosis("US").pendingOrdersStatus());
    }

    @Test
    void depositIsNotProfitAndAlreadyDebitedCostIsNotDeductedTwice() {
        start();
        var request = deposit("deposit-1", "100", "50", "150");
        assertNull(service.addEntry("owner-a", "US", request).metrics().investmentPnl());
        service.addEntry("owner-a", "US", request);
        assertEquals(1, service.view("owner-a", "US").entries().size());
        assertThrows(
                ResponseStatusException.class,
                () ->
                        service.addEntry(
                                "owner-a",
                                "US",
                                deposit("ambiguous-same-time", "150", "50", "200")));
        assertThrows(
                ResponseStatusException.class,
                () -> service.addEntry("owner-a", "US", deposit("deposit-1", "100", "51", "151")));
        cash("150", now.minusSeconds(10));
        var result = service.observe("owner-a", "US", new ObservationRequest(true));
        assertEquals(0, result.metrics().investmentPnl().signum());
        assertEquals(0, result.metrics().returnPercent().signum());
        assertEquals(0, n("150").compareTo(result.metrics().benchmarkEquity()));
        service.addEntry(
                "owner-a",
                "US",
                new EntryRequest(
                        "fee-1",
                        "COST",
                        n("1"),
                        now.minusSeconds(5),
                        n("150"),
                        n("149"),
                        "Debited fee"));
        cash("149", now);
        result = service.observe("owner-a", "US", new ObservationRequest(true));
        assertEquals(0, n("-1").compareTo(result.metrics().investmentPnl()));
        assertEquals(0, n("1").compareTo(result.metrics().recordedCosts()));
        assertFalse(result.monthly().isEmpty());
    }

    @Test
    void engineStateIsReadOnlyAndDoesNotAuthorizeExecution() {
        when(usState.isAutoTrading()).thenReturn(true);
        assertEquals("RUNNING", service.diagnosis("US").engineState());
        assertEquals("STOPPED", service.diagnosis("KR").engineState());
        assertFalse(start().readiness().automationEligible());
        verify(usState, atLeastOnce()).isAutoTrading();
        verify(krState).isAutoTrading();
        verifyNoMoreInteractions(krState, usState);
    }

    @Test
    void depositCannotHideObservedDrawdown() {
        start();
        service.addEntry("owner-a", "US", deposit("deposit-loss", "90", "50", "140"));
        cash("140", now);
        var result = service.observe("owner-a", "US", new ObservationRequest(true));
        assertEquals(0, n("-10").compareTo(result.metrics().investmentPnl()));
        assertEquals(0, n("-10").compareTo(result.metrics().returnPercent()));
        assertEquals(0, n("10").compareTo(result.metrics().drawdownPercent()));
    }

    @Test
    void externalOperatingCostReducesPnlWithoutChangingAccountNav() {
        start();
        service.addEntry(
                "owner-a",
                "US",
                new EntryRequest(
                        "ai-cost",
                        "EXTERNAL_COST",
                        n("5"),
                        now.minusSeconds(30),
                        n("100"),
                        n("100"),
                        "External AI bill"));
        cash("100", now);
        var result = service.observe("owner-a", "US", new ObservationRequest(true));
        assertEquals(0, n("-5").compareTo(result.metrics().investmentPnl()));
        assertEquals(0, n("5").compareTo(result.metrics().recordedCosts()));
        assertEquals(0, result.metrics().returnPercent().signum());
        assertEquals(0, result.metrics().drawdownPercent().signum());
        assertThrows(
                ResponseStatusException.class,
                () ->
                        service.addEntry(
                                "owner-a",
                                "US",
                                new EntryRequest(
                                        "bad-external",
                                        "EXTERNAL_COST",
                                        n("5"),
                                        now.minusSeconds(20),
                                        n("100"),
                                        n("95"),
                                        "External bill")));
    }

    @Test
    void unknownFlowsStaleQueriesAndInvalidEvidenceFailClosed() {
        start();
        assertThrows(
                ResponseStatusException.class,
                () -> service.observe("owner-a", "US", new ObservationRequest(true)));
        cash("120", now);
        var result = service.observe("owner-a", "US", new ObservationRequest(false));
        assertNull(result.metrics().investmentPnl());
        assertEquals("UNVERIFIED", result.metrics().status());
        assertThrows(
                ResponseStatusException.class,
                () -> service.addEntry("owner-a", "US", deposit("bad", "100", "50", "160")));
        assertThrows(
                ResponseStatusException.class,
                () ->
                        service.addEntry(
                                "owner-a",
                                "US",
                                new EntryRequest(
                                        "future",
                                        "DEPOSIT",
                                        n("1"),
                                        Instant.now().plusSeconds(60),
                                        n("120"),
                                        n("121"),
                                        "evidence")));
        cash("120", now.minusSeconds(300));
        assertEquals("UNAVAILABLE", service.diagnosis("US").quality());
        assertThrows(
                ResponseStatusException.class,
                () -> service.observe("owner-a", "US", new ObservationRequest(true)));
    }

    @Test
    void missingQuoteCannotBeTreatedAsZeroAndBenchmarkNeedsBaselineQuotes() {
        var h = new Holding("AAPL", "Synthetic", n("1"), n("100"), null, null, null, "USD");
        when(overview.overview())
                .thenReturn(
                        new KiwoomAccountOverviewResponse(
                                "KIWOOM",
                                now,
                                List.of(
                                        new Market(
                                                "US",
                                                "OK",
                                                "USD",
                                                "KIWOOM_REST",
                                                now,
                                                null,
                                                List.of(h),
                                                n("0"),
                                                ""))));
        assertNull(service.diagnosis("US").observedEquity());
        assertThrows(ResponseStatusException.class, this::start);
        h = new Holding("AAPL", "Synthetic", n("1"), n("100"), n("100"), null, null, "USD");
        when(overview.overview())
                .thenReturn(
                        new KiwoomAccountOverviewResponse(
                                "KIWOOM",
                                now,
                                List.of(
                                        new Market(
                                                "US",
                                                "OK",
                                                "USD",
                                                "KIWOOM_REST",
                                                now.minusSeconds(60),
                                                null,
                                                List.of(h),
                                                n("0"),
                                                ""))));
        start();
        cash("110", now);
        var result = service.observe("owner-a", "US", new ObservationRequest(true));
        assertEquals(0, n("10").compareTo(result.metrics().investmentPnl()));
        assertNull(result.metrics().benchmarkEquity());
        assertTrue(result.metrics().issues().contains("BASELINE_HOLDING_QUOTES_MISSING"));
    }
}
