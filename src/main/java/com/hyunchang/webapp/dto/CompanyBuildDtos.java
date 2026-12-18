package com.hyunchang.webapp.dto;

import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.List;

public final class CompanyBuildDtos {
    private CompanyBuildDtos() {}

    public record Action(
            @NotBlank @Pattern(regexp = "START|STOP|RETRY|UPDATE") String action,
            @NotNull @Min(0) Long version,
            @NotBlank @Pattern(regexp = "apps|tools") String target,
            @NotNull Boolean confirm,
            @Size(max = 2000) String instruction) {}

    public record Event(Instant at, String status, String summary) {}

    public record View(
            String status,
            String target,
            long version,
            String summary,
            String siteUrl,
            String sha256,
            String testSummary,
            Instant checkedAt,
            List<Event> history,
            boolean enabled) {}

    public record Manifest(
            Long taskId, String target, String status, String sha256, String title, String html) {}

    public record Result(
            @NotBlank @Pattern(regexp = "[a-f0-9]{64}") String sha256,
            @NotBlank @Pattern(regexp = "OK|ERROR|ROLLED_BACK") String status,
            @NotBlank @Pattern(regexp = "PASS|HASH|HTTP|FUNCTION|STORAGE") String code) {}

    public record Job(
            Long taskId,
            String owner,
            String lease,
            String target,
            String brief,
            String source,
            String failure) {}
}
