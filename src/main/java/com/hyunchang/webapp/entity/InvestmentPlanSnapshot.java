package com.hyunchang.webapp.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Entity
@Getter
@Setter
@Table(name = "investment_plan_snapshot")
public class InvestmentPlanSnapshot {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "plan_id", nullable = false)
    private InvestmentPlan plan;

    @Column(nullable = false)
    private Instant capturedAt;

    @Column(nullable = false)
    private Instant queriedAt;

    private Instant dataAsOf;

    @Column(nullable = false, precision = 30, scale = 8)
    private BigDecimal equity;

    @Column(nullable = false, precision = 30, scale = 8)
    private BigDecimal cash;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String holdingsJson;

    @Column(nullable = false)
    private boolean flowsConfirmed;

    @Column(nullable = false, length = 50)
    private String quality;
}
