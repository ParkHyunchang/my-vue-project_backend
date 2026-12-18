package com.hyunchang.webapp.service;

import com.hyunchang.webapp.service.ai.AiProviderChain;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** Deliberately nontransactional: external AI work never holds a database row lock. */
@Service
public class CompanyBuildService {
    private final CompanyBuildStore store;
    private final CompanyQuotaService quota;
    private final AiProviderChain ai;
    private final CompanyCompiler compiler;
    private final Executor executor;
    private final AtomicBoolean running = new AtomicBoolean();

    public CompanyBuildService(
            CompanyBuildStore store,
            CompanyQuotaService quota,
            AiProviderChain ai,
            CompanyCompiler compiler,
            @Qualifier("companyBuildExecutor") Executor executor) {
        this.store = store;
        this.quota = quota;
        this.ai = ai;
        this.compiler = compiler;
        this.executor = executor;
    }

    @Scheduled(fixedDelay = 15000, initialDelay = 30000)
    public void tick() {
        if (!store.enabled() || !running.compareAndSet(false, true)) return;
        try {
            executor.execute(
                    () -> {
                        try {
                            runOne();
                        } finally {
                            running.set(false);
                        }
                    });
        } catch (RuntimeException e) {
            running.set(false);
        }
    }

    void runOne() {
        if (!store.enabled()) return;
        store.recoverExpired();
        var job = store.claim();
        if (job == null) return;
        String source;
        try {
            if (!store.active(job)) return;
            quota.reserve(job.owner());
            if (!store.active(job)) return;
            var result =
                    ai.analyze(
                            compiler.prompt(job.brief(), job.target(), job.source(), job.failure()),
                            false);
            if (!result.success() || result.text() == null) {
                store.failure(job, false);
                return;
            }
            source = result.text();
        } catch (RuntimeException e) {
            store.failure(job, false);
            return;
        }
        if (!store.testing(job, source)) return;
        try {
            var artifact = compiler.compile(source);
            store.artifact(job, artifact.title(), artifact.html(), artifact.testSummary());
        } catch (IllegalArgumentException e) {
            store.compilerFailure(job, e.getMessage());
        } catch (RuntimeException e) {
            store.failure(job, false);
        }
    }
}
