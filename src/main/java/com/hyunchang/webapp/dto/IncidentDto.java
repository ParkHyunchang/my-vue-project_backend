package com.hyunchang.webapp.dto;

import java.time.Instant;

public record IncidentDto(
        String id, String method, String route, int status, int count, Instant lastSeenAt) {}
