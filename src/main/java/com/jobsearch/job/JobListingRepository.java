package com.jobsearch.job;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;

public interface JobListingRepository extends JpaRepository<JobListing, Long> {
    List<JobListing> findBySearchDateOrderByCreatedAtDesc(LocalDate searchDate);
}
