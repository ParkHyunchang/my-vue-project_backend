package com.hyunchang.webapp.service;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyunchang.webapp.dto.CompanyDeliveryDtos.Approval;
import com.hyunchang.webapp.entity.*;
import com.hyunchang.webapp.repository.*;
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
import org.springframework.transaction.support.TransactionTemplate;

class CompanyDeliveryPersistenceTest {
    SessionFactory factory;
    CompanyDeliveryService service;
    TransactionTemplate tx;
    Long id;

    @BeforeEach
    void setup() {
        factory =
                new Configuration()
                        .addAnnotatedClass(CompanyTask.class)
                        .addAnnotatedClass(CompanyDelivery.class)
                        .setProperty("hibernate.connection.driver_class", "org.h2.Driver")
                        .setProperty(
                                "hibernate.connection.url",
                                "jdbc:h2:mem:delivery_"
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
                        new CompanyDeliveryService(
                                repos.getRepository(CompanyTaskRepository.class),
                                repos.getRepository(CompanyDeliveryRepository.class),
                                new ObjectMapper().findAndRegisterModules()));
        proxy.addAdvice(
                new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        service = (CompanyDeliveryService) proxy.getProxy();
        id =
                tx.execute(
                        s -> {
                            var t = new CompanyTask();
                            t.setOwnerId("alice");
                            t.setTitle("Confirmed review market");
                            t.setBrief("brief");
                            t.setStatus("APPROVED");
                            t.setPayload("{\"revisionBrief\":\"개발자 이력서 첨삭 및 코드 리뷰 직거래\"}");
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

    @Test
    void simultaneousApprovalAndClaimHaveOnlyOneWinner() throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            var approved =
                    pool.invokeAll(List.<Callable<Boolean>>of(() -> approve(), () -> approve()));
            assertEquals(
                    1,
                    approved.stream()
                            .filter(
                                    f -> {
                                        try {
                                            return f.get();
                                        } catch (Exception e) {
                                            throw new AssertionError(e);
                                        }
                                    })
                            .count());
            var claims =
                    pool.invokeAll(
                            List.<Callable<Boolean>>of(
                                    () -> service.claim("alice") != null,
                                    () -> service.claim("alice") != null));
            assertEquals(
                    1,
                    claims.stream()
                            .filter(
                                    f -> {
                                        try {
                                            return f.get();
                                        } catch (Exception e) {
                                            throw new AssertionError(e);
                                        }
                                    })
                            .count());
            assertEquals("BUILDING", service.view("alice", id).status());
            assertNull(service.claim("bob"));
        }
    }

    private boolean approve() {
        try {
            service.approve("alice", id, new Approval(0L, "review-market", true));
            return true;
        } catch (org.springframework.web.server.ResponseStatusException e) {
            assertEquals(409, e.getStatusCode().value());
            return false;
        }
    }

    @Test
    void callerRollbackDoesNotLeaveAnExecutableQueueEntry() {
        assertThrows(
                IllegalStateException.class,
                () ->
                        tx.executeWithoutResult(
                                s -> {
                                    service.approve(
                                            "alice", id, new Approval(0L, "review-market", true));
                                    throw new IllegalStateException("rollback");
                                }));
        assertEquals("NONE", service.view("alice", id).status());
        assertNull(service.claim("alice"));
    }
}
