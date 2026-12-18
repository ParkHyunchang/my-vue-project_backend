package com.hyunchang.webapp.service;

import com.hyunchang.webapp.dto.IncidentDto;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Service;

/** Process-local, bounded observation only. No request data, persistence or AI calls. */
@Service
public class IncidentService {
    static final int MAX_INCIDENTS = 512;
    static final int MAX_PER_OWNER = 30;
    static final int MAX_OCCURRENCES = 1000;
    private final Clock clock;
    private final Map<Key, Entry> entries = new HashMap<>();

    public IncidentService() {
        this(Clock.systemUTC());
    }

    IncidentService(Clock clock) {
        this.clock = clock;
    }

    public synchronized void observe(String owner, String method, String route, int status) {
        if (owner == null
                || owner.isBlank()
                || owner.length() > 256
                || route == null
                || !route.startsWith("/api/")
                || route.length() > 512
                || method == null
                || !Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS")
                        .contains(method)
                || status < 500
                || status > 599) return;
        Instant now = clock.instant();
        prune(now);
        Key key = new Key(owner, method, route, status);
        Entry entry = entries.get(key);
        if (entry == null) {
            if (entries.keySet().stream().filter(k -> k.owner.equals(owner)).count()
                    >= MAX_PER_OWNER) evict(owner);
            if (entries.size() >= MAX_INCIDENTS) evict(null);
            entry = new Entry();
            entries.put(key, entry);
        }
        if (entry.times.size() == MAX_OCCURRENCES) entry.times.removeFirst();
        entry.times.addLast(now);
    }

    public synchronized List<IncidentDto> list(String owner) {
        prune(clock.instant());
        return entries.entrySet().stream()
                .filter(e -> e.getKey().owner.equals(owner))
                .map(
                        e ->
                                new IncidentDto(
                                        e.getValue().id,
                                        e.getKey().method,
                                        e.getKey().route,
                                        e.getKey().status,
                                        e.getValue().times.size(),
                                        e.getValue().times.getLast()))
                .sorted(
                        Comparator.comparing(IncidentDto::lastSeenAt)
                                .reversed()
                                .thenComparing(IncidentDto::id))
                .toList();
    }

    public synchronized List<IncidentDto> dismiss(String owner, String id) {
        entries.entrySet()
                .removeIf(e -> e.getKey().owner.equals(owner) && e.getValue().id.equals(id));
        return list(owner);
    }

    private void prune(Instant now) {
        Instant cutoff = now.minus(Duration.ofHours(24));
        entries.values()
                .removeIf(
                        entry -> {
                            while (!entry.times.isEmpty()
                                    && !entry.times.getFirst().isAfter(cutoff))
                                entry.times.removeFirst();
                            return entry.times.isEmpty();
                        });
    }

    private void evict(String owner) {
        entries.entrySet().stream()
                .filter(e -> owner == null || e.getKey().owner.equals(owner))
                .min(Comparator.comparing(e -> e.getValue().times.getLast()))
                .map(Map.Entry::getKey)
                .ifPresent(entries::remove);
    }

    private record Key(String owner, String method, String route, int status) {}

    private static final class Entry {
        final String id = UUID.randomUUID().toString();
        final ArrayDeque<Instant> times = new ArrayDeque<>();
    }
}
