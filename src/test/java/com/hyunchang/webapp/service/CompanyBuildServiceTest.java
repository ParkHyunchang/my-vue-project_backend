package com.hyunchang.webapp.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.hyunchang.webapp.dto.CompanyBuildDtos.Job;
import com.hyunchang.webapp.service.ai.AiProviderChain;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class CompanyBuildServiceTest {
    CompanyBuildStore store = mock(CompanyBuildStore.class);
    CompanyQuotaService quota = mock(CompanyQuotaService.class);
    AiProviderChain ai = mock(AiProviderChain.class);
    CompanyCompiler compiler = mock(CompanyCompiler.class);
    CompanyBuildService service =
            new CompanyBuildService(store, quota, ai, compiler, Runnable::run);
    Job job = new Job(1L, "alice", "lease", "tools", "brief", null, null);

    @BeforeEach
    void setup() {
        when(store.enabled()).thenReturn(true);
        when(store.claim()).thenReturn(job);
        when(store.active(job)).thenReturn(true);
        when(compiler.prompt(anyString(), anyString(), isNull(), isNull()))
                .thenReturn("synthetic prompt");
        when(ai.analyze(anyString(), eq(false)))
                .thenAnswer(
                        i -> {
                            assertFalse(
                                    TransactionSynchronizationManager.isActualTransactionActive());
                            return new AiProviderChain.ChainResult(
                                    true, "mock", "mock", "source", null, List.of());
                        });
        when(store.testing(job, "source")).thenReturn(true);
        when(compiler.compile("source"))
                .thenReturn(new CompanyCompiler.Artifact("title", "html", "passed"));
    }

    @Test
    void reserveBeforeAiAndPersistOnlyAfterTesting() {
        service.tick();
        var order = inOrder(quota, ai, store);
        order.verify(store).recoverExpired();
        order.verify(store).claim();
        order.verify(store).active(job);
        order.verify(quota).reserve("alice");
        order.verify(store).active(job);
        order.verify(ai).analyze("synthetic prompt", false);
        order.verify(store).testing(job, "source");
        order.verify(store).artifact(job, "title", "html", "passed");
    }

    @Test
    void disabledDoesNotUseQuotaOrModel() {
        when(store.enabled()).thenReturn(false);
        service.tick();
        verifyNoInteractions(quota, ai, compiler);
    }

    @Test
    void quotaFailureDoesNotCallAiOrAutomaticallyRetry() {
        doThrow(new IllegalStateException("quota")).when(quota).reserve("alice");
        service.tick();
        verifyNoInteractions(ai);
        verify(store).failure(job, false);
    }

    @Test
    void cancelledBeforeOrDuringModelCannotPublish() {
        when(store.testing(job, "source")).thenReturn(false);
        service.tick();
        verify(compiler, never()).compile(anyString());
        verify(store, never()).artifact(any(), anyString(), anyString(), anyString());
    }

    @Test
    void invalidCompiledModelAllowsBoundedRepair() {
        when(compiler.compile("source"))
                .thenThrow(new IllegalArgumentException("synthetic failure"));
        service.tick();
        verify(store).compilerFailure(job, "synthetic failure");
    }

    @Test
    void queuedExecutorDoesNotBlockOrEnqueueDuplicateTicks() {
        List<Runnable> pending = new ArrayList<>();
        var async = new CompanyBuildService(store, quota, ai, compiler, pending::add);
        async.tick();
        async.tick();
        assertEquals(1, pending.size());
        verify(store, never()).claim();
        pending.removeFirst().run();
        async.tick();
        assertEquals(1, pending.size());
    }
}
