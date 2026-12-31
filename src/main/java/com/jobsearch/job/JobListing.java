package com.jobsearch.job;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

@Entity
@Table(name = "job_listings", indexes = {
        @Index(name = "idx_listing_date", columnList = "searchDate"),
        @Index(name = "idx_listing_execution", columnList = "executionId")
})
@Getter
@Setter
@NoArgsConstructor
public class JobListing {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private LocalDate searchDate;

    private Long executionId;

    @Column(nullable = false)
    private String title;

    @Column(length = 2048)
    private String sourceUrl;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(length = 10000, nullable = false)
    private Map<String, Object> summary;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    public JobListing(LocalDate searchDate, String title, String sourceUrl, Map<String, Object> summary) {
        this.searchDate = searchDate;
        this.title = title;
        this.sourceUrl = sourceUrl;
        this.summary = summary;
        this.createdAt = LocalDateTime.now();
    }
}
