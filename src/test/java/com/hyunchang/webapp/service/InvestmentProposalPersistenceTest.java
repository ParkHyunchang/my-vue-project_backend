package com.hyunchang.webapp.service;

import static org.junit.jupiter.api.Assertions.*;

import com.hyunchang.webapp.entity.InvestmentProposal;
import com.hyunchang.webapp.repository.InvestmentProposalRepository;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.*;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.orm.jpa.*;
import org.springframework.transaction.support.TransactionTemplate;

class InvestmentProposalPersistenceTest {
    SessionFactory factory;
    TransactionTemplate tx;
    InvestmentProposalRepository repository;

    @BeforeEach
    void setup() {
        factory =
                new Configuration()
                        .addAnnotatedClass(InvestmentProposal.class)
                        .setProperty("hibernate.connection.driver_class", "org.h2.Driver")
                        .setProperty(
                                "hibernate.connection.url",
                                "jdbc:h2:mem:proposal_" + UUID.randomUUID() + ";MODE=MySQL")
                        .setProperty("hibernate.connection.username", "sa")
                        .setProperty("hibernate.connection.password", "")
                        .setProperty("hibernate.hbm2ddl.auto", "create-drop")
                        .buildSessionFactory();
        tx = new TransactionTemplate(new JpaTransactionManager(factory));
        repository =
                new JpaRepositoryFactory(
                                SharedEntityManagerCreator.createSharedEntityManager(factory))
                        .getRepository(InvestmentProposalRepository.class);
    }

    @AfterEach
    void close() {
        factory.close();
    }

    InvestmentProposal row(String owner, String status) {
        var row = new InvestmentProposal();
        row.setOwnerId(owner);
        row.setMarket("US");
        row.setStatus(status);
        row.setCreatedAt(Instant.now());
        row.setExpiresAt(Instant.now().plusSeconds(900));
        row.setPayload("{\"immutable\":\"source\"}");
        if ("OBSERVING".equals(status)) row.setObservationKey(owner + ":US");
        return row;
    }

    @Test
    void databaseAllowsManyPendingButOnlyOneActiveObservationPerUserAndMarket() {
        tx.executeWithoutResult(
                s -> {
                    repository.saveAndFlush(row("alice", "PROPOSED"));
                    repository.saveAndFlush(row("alice", "PROPOSED"));
                    repository.saveAndFlush(row("alice", "OBSERVING"));
                });
        assertThrows(
                RuntimeException.class,
                () ->
                        tx.executeWithoutResult(
                                s -> repository.saveAndFlush(row("alice", "OBSERVING"))));
        tx.executeWithoutResult(s -> repository.saveAndFlush(row("bob", "OBSERVING")));
        assertEquals(3, repository.findTop20ByOwnerIdAndMarketOrderByIdDesc("alice", "US").size());
        var active =
                repository
                        .findFirstByOwnerIdAndMarketAndStatus("alice", "US", "OBSERVING")
                        .orElseThrow();
        assertTrue(repository.findByIdAndOwnerIdAndMarket(active.getId(), "bob", "US").isEmpty());
        assertEquals("{\"immutable\":\"source\"}", active.getPayload());
    }

    @Test
    void optimisticVersionPreventsConcurrentRejectFromOverwritingApproval() {
        var id = tx.execute(s -> repository.saveAndFlush(row("alice", "PROPOSED")).getId());
        var approval = repository.findById(id).orElseThrow();
        var rejection = repository.findById(id).orElseThrow();
        approval.setStatus("OBSERVING");
        approval.setObservationKey("alice:US");
        tx.executeWithoutResult(s -> repository.saveAndFlush(approval));
        rejection.setStatus("REJECTED");
        assertThrows(
                RuntimeException.class,
                () -> tx.executeWithoutResult(s -> repository.saveAndFlush(rejection)));
        assertEquals("OBSERVING", repository.findById(id).orElseThrow().getStatus());
    }
}
