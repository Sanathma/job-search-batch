package com.jobsearch.job;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface JobListingRepository extends JpaRepository<JobListing, Long> {
    List<JobListing> findBySearchDateOrderByCreatedAtDesc(LocalDate searchDate);

    Optional<JobListing> findFirstBySearchDateOrderByCreatedAtDescIdDesc(LocalDate searchDate);

    List<JobListing> findBySearchDateAndExecutionIdIsNullOrderByCreatedAtDesc(LocalDate searchDate);

    List<JobListing> findByExecutionIdOrderByCreatedAtDesc(Long executionId);
}
