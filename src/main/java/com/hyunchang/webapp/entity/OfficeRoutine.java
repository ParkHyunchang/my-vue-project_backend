package com.hyunchang.webapp.entity;

import jakarta.persistence.*;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

@Entity
@Getter
@Setter
@Table(name = "office_routine", indexes = @Index(name = "idx_office_due", columnList = "next_due"))
public class OfficeRoutine {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long accountId;

    @Column(nullable = false, length = 100)
    private String ownerId;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String brief;

    @Column(name = "next_due", nullable = false)
    private LocalDate nextDue;

    @Column(nullable = false)
    private int intervalDays;

    @Version private long version;
}
