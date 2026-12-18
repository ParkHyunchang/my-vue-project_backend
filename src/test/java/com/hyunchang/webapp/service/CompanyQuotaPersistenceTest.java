package com.hyunchang.webapp.service;

import static org.junit.jupiter.api.Assertions.*;

import com.hyunchang.webapp.entity.*;
import com.hyunchang.webapp.repository.CompanyUsageRepository;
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
import org.springframework.web.server.ResponseStatusException;

class CompanyQuotaPersistenceTest {
    SessionFactory factory;
    CompanyQuotaService service;
    TransactionTemplate tx;

    @BeforeEach
    void setup() {
        factory =
                new Configuration()
                        .addAnnotatedClass(User.class)
                        .addAnnotatedClass(CompanyUsage.class)
                        .setProperty("hibernate.connection.driver_class", "org.h2.Driver")
                        .setProperty(
                                "hibernate.connection.url",
                                "jdbc:h2:mem:company_" + UUID.randomUUID() + ";LOCK_TIMEOUT=10000")
                        .setProperty("hibernate.connection.username", "sa")
                        .setProperty("hibernate.connection.password", "")
                        .setProperty("hibernate.hbm2ddl.auto", "create-drop")
                        .buildSessionFactory();
        var manager = new JpaTransactionManager(factory);
        tx = new TransactionTemplate(manager);
        var em = SharedEntityManagerCreator.createSharedEntityManager(factory);
        var repo = new JpaRepositoryFactory(em).getRepository(CompanyUsageRepository.class);
        var proxy = new ProxyFactory(new CompanyQuotaService(repo));
        proxy.addAdvice(
                new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        service = (CompanyQuotaService) proxy.getProxy();
        tx.executeWithoutResult(
                s -> {
                    for (String user : List.of("alice", "bob"))
                        em.persist(
                                User.builder()
                                        .userId(user)
                                        .name(user)
                                        .email(user + "@example.invalid")
                                        .password("test-only")
                                        .role("ADMIN")
                                        .build());
                });
    }

    @AfterEach
    void close() {
        factory.close();
    }

    @Test
    void concurrentReservationsCannotExceedPerOwnerLimit() throws Exception {
        try (var pool = Executors.newFixedThreadPool(4)) {
            var jobs = new ArrayList<Callable<Boolean>>();
            for (int i = 0; i < 25; i++)
                jobs.add(
                        () -> {
                            try {
                                service.reserve("alice");
                                return true;
                            } catch (ResponseStatusException e) {
                                assertEquals(429, e.getStatusCode().value());
                                return false;
                            }
                        });
            int passed = 0;
            for (var result : pool.invokeAll(jobs)) if (result.get()) passed++;
            assertEquals(20, passed);
            assertEquals(20, service.used("alice"));
            assertEquals(0, service.used("bob"));
            service.reserve("bob");
            assertEquals(1, service.used("bob"));
        }
    }

    @Test
    void reservationSurvivesCallerFailureAndDoesNotCreateUnknownOwners() {
        assertThrows(
                IllegalStateException.class,
                () ->
                        tx.executeWithoutResult(
                                s -> {
                                    service.reserve("alice");
                                    throw new IllegalStateException("simulated upstream failure");
                                }));
        assertEquals(1, service.used("alice"));
        assertThrows(ResponseStatusException.class, () -> service.reserve("unknown-owner"));
        assertEquals(0, service.used("unknown-owner"));
    }
}
