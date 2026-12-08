package com.hyunchang.webapp.dto;

import jakarta.validation.constraints.NotBlank;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class InvestmentProposalDtos {
    private InvestmentProposalDtos() {}

    public record Confirmation(@NotBlank String confirmation) {}

    public record Item(
            String symbol,
            String name,
            String action,
            BigDecimal quantity,
            BigDecimal price,
            BigDecimal targetWeightPercent,
            BigDecimal currentWeightPercent,
            BigDecimal estimatedCost,
            String reason) {}

    public record Simulation(
            String status,
            BigDecimal equity,
            BigDecimal returnPercent,
            BigDecimal benchmarkEquity,
            BigDecimal excessPnl,
            List<String> issues) {}

    public record Response(
            Long id,
            Instant createdAt,
            Instant expiresAt,
            String status,
            String provider,
            String report,
            String reason,
            List<String> limitations,
            List<Item> items,
            BigDecimal cashAfter,
            BigDecimal estimatedCost,
            Instant sourceQueriedAt,
            Simulation simulation,
            boolean automationEligible,
            List<String> automationReasons) {}
}
