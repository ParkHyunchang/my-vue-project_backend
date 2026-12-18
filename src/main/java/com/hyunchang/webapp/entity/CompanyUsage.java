package com.hyunchang.webapp.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "company_usage", indexes = @Index(columnList = "ownerId,usageDate"))
@Getter
@Setter
public class CompanyUsage {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String ownerId;

    @Column(nullable = false)
    private LocalDate usageDate;

    @Column(nullable = false)
    private Instant reservedAt;
}
