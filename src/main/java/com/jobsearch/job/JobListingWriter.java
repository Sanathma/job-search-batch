package com.jobsearch.job;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Commits each listing in its own transaction, so it is visible to progress polling
 * while the surrounding batch step is still running, and is kept if the step fails.
 */
@Component
@RequiredArgsConstructor
public class JobListingWriter {
    private final JobListingRepository repository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public JobListing save(JobListing listing) {
        return repository.save(listing);
    }
}
