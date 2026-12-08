package com.hyunchang.webapp.dto;

import com.hyunchang.webapp.dto.KiwoomAccountOverviewResponse.Holding;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class InvestmentPlanDtos {
    private InvestmentPlanDtos() {}

    public record StartRequest(
            @NotBlank @Pattern(regexp = "START_OBSERVATION_PLAN") String confirmation) {}

    public record ObservationRequest(boolean flowsConfirmed) {}

    public record EntryRequest(
            @NotBlank @Size(max = 100) String reference,
            @NotBlank @Pattern(regexp = "DEPOSIT|COST|EXTERNAL_COST") String type,
            @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 16, fraction = 8)
                    BigDecimal amount,
            @NotNull Instant occurredAt,
            @NotNull @DecimalMin("0") @Digits(integer = 16, fraction = 8) BigDecimal beforeEquity,
            @NotNull @DecimalMin("0") @Digits(integer = 16, fraction = 8) BigDecimal afterEquity,
            @NotBlank @Size(max = 1000) String evidenceNote) {}

    public record Diagnosis(
            String market,
            String currency,
            String status,
            Instant queriedAt,
            Instant dataAsOf,
            BigDecimal observedEquity,
            BigDecimal cash,
            List<Holding> holdings,
            String quality,
            List<String> issues,
            String engineState,
            boolean automationEligible,
            BigDecimal orderableCash,
            String pendingOrdersStatus) {}

    public record Plan(
            Long id,
            String market,
            String currency,
            Instant startDate,
            Instant endDate,
            BigDecimal baselineEquity,
            List<Holding> baselineHoldings,
            String mode) {}

    public record Snapshot(
            Long id,
            Instant capturedAt,
            Instant queriedAt,
            Instant dataAsOf,
            BigDecimal equity,
            BigDecimal cash,
            List<Holding> holdings,
            boolean flowsConfirmed,
            String quality) {}

    public record Entry(
            Long id,
            String reference,
            String type,
            BigDecimal amount,
            Instant occurredAt,
            BigDecimal beforeEquity,
            BigDecimal afterEquity,
            String evidenceNote,
            Instant recordedAt) {}

    public record Metrics(
            BigDecimal netDeposits,
            BigDecimal recordedCosts,
            BigDecimal investmentPnl,
            BigDecimal returnPercent,
            BigDecimal drawdownPercent,
            BigDecimal benchmarkEquity,
            BigDecimal benchmarkReturnPercent,
            String status,
            List<String> issues) {}

    public record Monthly(
            String month,
            Instant firstObservedAt,
            Instant lastObservedAt,
            BigDecimal deposits,
            BigDecimal costs,
            BigDecimal investmentPnl,
            BigDecimal returnPercent,
            String status) {}

    public record Readiness(
            boolean automationEligible, String engineState, List<String> blockers) {}

    public record View(
            boolean exists,
            Plan plan,
            Snapshot latest,
            Metrics metrics,
            List<Monthly> monthly,
            List<Entry> entries,
            Readiness readiness) {}
}
