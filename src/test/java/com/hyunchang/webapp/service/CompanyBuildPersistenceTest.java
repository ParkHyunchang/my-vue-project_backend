package com.hyunchang.webapp.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyunchang.webapp.dto.CompanyBuildDtos.*;
import com.hyunchang.webapp.entity.*;
import com.hyunchang.webapp.repository.*;
import com.hyunchang.webapp.service.ai.AiProviderChain;
import java.time.Instant;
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
import org.springframework.transaction.support.*;

class CompanyBuildPersistenceTest {
    SessionFactory factory;
    CompanyBuildStore store;
    TransactionTemplate tx;
    Long id;

    @BeforeEach
    void setup() {
        factory =
                new Configuration()
                        .addAnnotatedClass(CompanyTask.class)
                        .addAnnotatedClass(CompanyBuild.class)
                        .setProperty("hibernate.connection.driver_class", "org.h2.Driver")
                        .setProperty(
                                "hibernate.connection.url",
                                "jdbc:h2:mem:build_"
                                        + UUID.randomUUID()
                                        + ";MODE=MySQL;LOCK_TIMEOUT=10000")
                        .setProperty("hibernate.connection.username", "sa")
                        .setProperty("hibernate.connection.password", "")
                        .setProperty("hibernate.hbm2ddl.auto", "create-drop")
                        .buildSessionFactory();
        var manager = new JpaTransactionManager(factory);
        tx = new TransactionTemplate(manager);
        var em = SharedEntityManagerCreator.createSharedEntityManager(factory);
        var repos = new JpaRepositoryFactory(em);
        var proxy =
                new ProxyFactory(
                        new CompanyBuildStore(
                                repos.getRepository(CompanyBuildRepository.class),
                                repos.getRepository(CompanyTaskRepository.class),
                                new ObjectMapper().findAndRegisterModules(),
                                true,
                                "alice"));
        proxy.addAdvice(
                new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        store = (CompanyBuildStore) proxy.getProxy();
        id =
                tx.execute(
                        s -> {
                            var t = new CompanyTask();
                            t.setOwnerId("alice");
                            t.setTitle("private business plan");
                            t.setBrief("approved brief");
                            t.setPayload("{}");
                            t.setStatus("APPROVED");
                            t.setCreatedAt(Instant.now());
                            t.setUpdatedAt(Instant.now());
                            em.persist(t);
                            em.flush();
                            return t.getId();
                        });
    }

    @AfterEach
    void close() {
        factory.close();
    }

    void start() {
        store.action("alice", id, new Action("START", 0L, "tools", true, "requirement"));
    }

    @Test
    void concurrentClaimsHaveOneWinner() throws Exception {
        start();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var futures = pool.invokeAll(List.<Callable<Job>>of(store::claim, store::claim));
            int count = 0;
            for (var future : futures) if (future.get() != null) count++;
            assertEquals(1, count);
        }
    }

    @Test
    void modelCallHasNoTransactionAndStopWinsDuringCall() {
        start();
        var quota = mock(CompanyQuotaService.class);
        var ai = mock(AiProviderChain.class);
        var compiler = mock(CompanyCompiler.class);
        when(compiler.prompt(anyString(), anyString(), isNull(), isNull())).thenReturn("prompt");
        when(ai.analyze("prompt", false))
                .thenAnswer(
                        i -> {
                            assertFalse(
                                    TransactionSynchronizationManager.isActualTransactionActive());
                            var current = store.view("alice", id);
                            store.action(
                                    "alice",
                                    id,
                                    new Action("STOP", current.version(), "tools", true, null));
                            return new AiProviderChain.ChainResult(
                                    true, "mock", "mock", "late source", null, List.of());
                        });
        new CompanyBuildService(store, quota, ai, compiler, Runnable::run).tick();
        assertEquals("STOPPED", store.view("alice", id).status());
        verify(compiler, never()).compile(anyString());
    }

    @Test
    void healthyMonitoringDoesNotInvalidateUserActionVersion() {
        start();
        var job = store.claim();
        store.testing(job, "source");
        store.artifact(job, "public title", "<html>safe</html>", "passed");
        var before = store.view("alice", id);
        store.result("alice", id, new Result(before.sha256(), "OK", "PASS"));
        var live = store.view("alice", id);
        store.result("alice", id, new Result(live.sha256(), "OK", "PASS"));
        var checked = store.view("alice", id);
        assertEquals(live.version(), checked.version());
        assertEquals(live.history().size(), checked.history().size());
        assertNotNull(checked.checkedAt());
        store.action("alice", id, new Action("STOP", live.version(), "tools", true, null));
        assertEquals("STOPPED", store.view("alice", id).status());
    }

    @Test
    void startRollbackLeavesNoQueue() {
        assertThrows(
                IllegalStateException.class,
                () ->
                        tx.executeWithoutResult(
                                s -> {
                                    start();
                                    throw new IllegalStateException("rollback");
                                }));
        assertEquals("NONE", store.view("alice", id).status());
        assertNull(store.claim());
    }
}
