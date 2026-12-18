package com.hyunchang.webapp.dto;

import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class CompanyDtos {
    private CompanyDtos() {}

    public record Create(
            @NotBlank @Size(max = 200) String title, @NotBlank @Size(max = 12000) String brief) {}

    public record Action(
            @NotBlank @Pattern(regexp = "RUN|APPROVE|REVISE|REWORK|DECIDE|CANCEL|CODEX_RESULT")
                    String action,
            @NotNull @Min(0) Long version,
            @Size(max = 20000) String text,
            String role) {
        public Action(String action, Long version, String text) {
            this(action, version, text, null);
        }
    }

    public record Step(String role, String report, String provider) {}

    public record Revision(
            int revision, List<Step> steps, String feedback, Instant recordedAt, String request) {}

    public record Activity(String action, String role, Instant recordedAt, Integer revision) {}

    public record Payload(
            List<Step> steps,
            String feedback,
            List<Revision> history,
            String revisionBrief,
            Map<String, String> directions,
            String reworkRole,
            List<Activity> activities,
            com.fasterxml.jackson.databind.JsonNode maintenance) {
        public Payload(
                List<Step> steps,
                String feedback,
                List<Revision> history,
                String revisionBrief,
                Map<String, String> directions,
                String reworkRole,
                List<Activity> activities) {
            this(steps, feedback, history, revisionBrief, directions, reworkRole, activities, null);
        }

        public Payload {
            activities = activities == null ? List.of() : List.copyOf(activities);
        }

        public Payload(
                List<Step> steps,
                String feedback,
                List<Revision> history,
                String revisionBrief,
                Map<String, String> directions,
                String reworkRole) {
            this(steps, feedback, history, revisionBrief, directions, reworkRole, List.of());
        }

        public Payload(
                List<Step> steps, String feedback, List<Revision> history, String revisionBrief) {
            this(steps, feedback, history, revisionBrief, Map.of(), null);
        }
    }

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
            String revisionBrief,
            List<Activity> activities) {
        public Task(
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
                String revisionBrief) {
            this(
                    id,
                    title,
                    brief,
                    status,
                    version,
                    steps,
                    feedback,
                    createdAt,
                    updatedAt,
                    history,
                    revisionBrief,
                    List.of());
        }
    }

    public record View(List<Task> tasks, long used, int limit) {}
}
