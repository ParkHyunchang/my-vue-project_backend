package com.hyunchang.webapp.entity;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "company_build")
@Getter
@Setter
public class CompanyBuild {
    @Id private Long taskId;

    @Column(nullable = false, length = 100)
    private String ownerId;

    @Version private long version;

    @Column(nullable = false, length = 16)
    private String target;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(nullable = false, columnDefinition = "LONGTEXT")
    private String brief;

    @Column(columnDefinition = "TEXT")
    private String instruction;

    @Column(columnDefinition = "LONGTEXT")
    private String source;

    @Column(columnDefinition = "LONGTEXT")
    private String html;

    @Column(length = 64)
    private String sha256;

    @Column(length = 64)
    private String lease;

    @Column(columnDefinition = "TEXT")
    private String summary;

    @Column(columnDefinition = "TEXT")
    private String testSummary;

    @Column(nullable = false, columnDefinition = "LONGTEXT")
    private String history;

    private int compilationRepairs;
    private int operationalRepairs;
    private int infrastructureRetries;
    private Instant checkedAt;

    @Column(nullable = false)
    private Instant updatedAt;
}
