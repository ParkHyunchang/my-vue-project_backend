package com.hyunchang.webapp.dto;

import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.List;

public final class MaintenanceDtos {
    private MaintenanceDtos() {}

    public record Issue(
            String id,
            String code,
            String title,
            String detail,
            String status,
            Instant detectedAt,
            Instant resolvedAt,
            String resolution,
            Long fixTaskId) {}

    public record Task(
            Long taskId, String title, long version, Instant lastCheckedAt, List<Issue> issues) {}

    public record View(List<Task> tasks) {}

    public record Action(
            @NotBlank @Pattern(regexp = "CREATE_FIX|RESOLVE") String action,
            @NotNull @Min(0) Long version,
            @Size(max = 3000) String text) {}
}
