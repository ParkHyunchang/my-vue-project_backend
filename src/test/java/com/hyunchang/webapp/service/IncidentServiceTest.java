package com.hyunchang.webapp.service;

import static org.junit.jupiter.api.Assertions.*;

import java.time.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;

class IncidentServiceTest {
    static class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-18T00:00:00Z");

        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        public Clock withZone(ZoneId zone) {
            return this;
        }

        public Instant instant() {
            return now;
        }
    }

    @Test
    void ownsCountsAndDismissalAndExpiresIndividualOccurrences() {
        var clock = new MutableClock();
        var service = new IncidentService(clock);
        service.observe("alice", "GET", "/api/tasks/{id}", 503);
        var id = service.list("alice").getFirst().id();
        clock.now = clock.now.plusSeconds(3600);
        service.observe("alice", "GET", "/api/tasks/{id}", 503);
        service.observe("bob", "GET", "/api/tasks/{id}", 503);
        assertEquals(2, service.list("alice").getFirst().count());
        assertEquals(1, service.dismiss("bob", id).size());
        assertEquals(2, service.list("alice").getFirst().count());
        clock.now = clock.now.plusSeconds(23 * 3600);
        assertEquals(1, service.list("alice").getFirst().count());
        assertTrue(service.dismiss("alice", id).isEmpty());
        clock.now = clock.now.plusSeconds(3600);
        assertTrue(service.list("bob").isEmpty());
    }

    @Test
    void boundsPerOwnerAndOccurrenceMemory() {
        var service = new IncidentService();
        for (int i = 0; i < 40; i++) service.observe("alice", "GET", "/api/test/" + i, 500);
        assertEquals(IncidentService.MAX_PER_OWNER, service.list("alice").size());
        for (int i = 0; i < 1200; i++) service.observe("bob", "POST", "/api/test", 500);
        assertEquals(IncidentService.MAX_OCCURRENCES, service.list("bob").getFirst().count());
        for (int i = 0; i < 600; i++) service.observe("owner" + i, "GET", "/api/test", 500);
        int total = service.list("alice").size() + service.list("bob").size();
        for (int i = 0; i < 600; i++) total += service.list("owner" + i).size();
        assertEquals(IncidentService.MAX_INCIDENTS, total);
    }

    @Test
    void parallelUpdatesAreNotLost() throws Exception {
        var service = new IncidentService();
        try (var pool = Executors.newFixedThreadPool(4)) {
            var jobs = new java.util.ArrayList<Future<?>>();
            for (int i = 0; i < 100; i++)
                jobs.add(pool.submit(() -> service.observe("alice", "GET", "/api/test", 500)));
            for (var job : jobs) job.get();
        }
        assertEquals(100, service.list("alice").getFirst().count());
    }

    @Test
    void rejectsNonFailuresAndInvalidRoutes() {
        var service = new IncidentService();
        service.observe("alice", "GET", "/api/test", 404);
        service.observe("alice", "GET", "/other", 500);
        assertTrue(service.list("alice").isEmpty());
    }
}
