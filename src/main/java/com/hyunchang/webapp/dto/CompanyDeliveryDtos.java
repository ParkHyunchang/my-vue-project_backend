package com.hyunchang.webapp.dto;

import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.List;

public final class CompanyDeliveryDtos {
    private CompanyDeliveryDtos() {}

    public record Approval(
            @NotNull @Min(0) Long version,
            @NotBlank @Pattern(regexp = "review-market") String target,
            @NotNull Boolean confirm) {}

    public record Event(Instant at, String status, String summary) {}

    public record View(
            String status,
            String commitSha,
            String siteUrl,
            String summary,
            Instant updatedAt,
            Instant checkedAt,
            String health,
            Long revenueKrw,
            String testSummary,
            List<Event> history) {}

    public record Claim(Long taskId, String lease, String title) {}

    public record Live(Long taskId, String lease, String siteUrl, String commitSha) {}

    public record Progress(
            @NotBlank @Size(max = 64) String lease,
            @NotBlank @Pattern(regexp = "BUILDING|TESTING|DEPLOYING|LIVE|FAILED") String status,
            @Pattern(regexp = "[a-fA-F0-9]{7,64}") String commitSha,
            @Size(max = 2048) String siteUrl,
            @Size(max = 4000) String summary,
            @Pattern(regexp = "OK|ERROR|ROLLED_BACK") String health,
            @Size(max = 8000) String testSummary,
            @PositiveOrZero Long revenueKrw) {
        public Progress(
                String lease,
                String status,
                String commitSha,
                String siteUrl,
                String summary,
                String health,
                String testSummary) {
            this(lease, status, commitSha, siteUrl, summary, health, testSummary, null);
        }
    }
}
