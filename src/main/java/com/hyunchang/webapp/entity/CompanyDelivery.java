package com.hyunchang.webapp.entity;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "company_delivery")
@Getter
@Setter
public class CompanyDelivery {
    @Id private Long taskId;

    @Column(nullable = false, unique = true, length = 100)
    private String ownerId;

    @Version private long version;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(length = 64)
    private String lease;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(nullable = false, columnDefinition = "LONGTEXT")
    private String brief;

    @Column(length = 64)
    private String commitSha;

    @Column(length = 2048)
    private String siteUrl;

    @Column(columnDefinition = "TEXT")
    private String summary;

    @Column(length = 20)
    private String health;

    @Column(columnDefinition = "TEXT")
    private String testSummary;

    @Column(nullable = false)
    private Instant updatedAt;

    private Instant checkedAt;
    private Long revenueKrw;

    @Column(nullable = false, columnDefinition = "LONGTEXT")
    private String history;
}
