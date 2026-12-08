package com.hyunchang.webapp.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Entity
@Getter
@Setter
@Table(
        name = "investment_plan_entry",
        uniqueConstraints = @UniqueConstraint(columnNames = {"plan_id", "reference"}))
public class InvestmentPlanEntry {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "plan_id", nullable = false)
    private InvestmentPlan plan;

    @Column(nullable = false, length = 100)
    private String reference;

    @Column(nullable = false, length = 20)
    private String type;

    @Column(nullable = false, precision = 30, scale = 8)
    private BigDecimal amount;

    @Column(nullable = false)
    private Instant occurredAt;

    @Column(nullable = false, precision = 30, scale = 8)
    private BigDecimal beforeEquity;

    @Column(nullable = false, precision = 30, scale = 8)
    private BigDecimal afterEquity;

    @Column(nullable = false, length = 1000)
    private String evidenceNote;

    @Column(nullable = false)
    private Instant recordedAt;
}
