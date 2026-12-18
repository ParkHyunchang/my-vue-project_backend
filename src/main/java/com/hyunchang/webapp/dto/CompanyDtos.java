package com.hyunchang.webapp.dto;

import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.List;

public final class CompanyDtos {
    private CompanyDtos() {}

    public record Create(
            @NotBlank @Size(max = 200) String title, @NotBlank @Size(max = 12000) String brief) {}

    public record Action(
            @NotBlank @Pattern(regexp = "RUN|APPROVE|REVISE|CANCEL|CODEX_RESULT") String action,
            @NotNull @Min(0) Long version,
            @Size(max = 20000) String text) {}

    public record Step(String role, String report, String provider) {}

    public record Revision(
            int revision, List<Step> steps, String feedback, Instant recordedAt, String request) {}

    public record Payload(
            List<Step> steps, String feedback, List<Revision> history, String revisionBrief) {}

    public record Task(
            Long id,
            String title,
            String brief,
            String status,
            long version,
            List<Step> steps,
            String feedback,
            Instant createdAt,
            Instant updatedAt,
            List<Revision> history,
            String revisionBrief) {}

    public record View(List<Task> tasks, long used, int limit) {}
}
