package com.jobsearch.job;

import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import java.util.UUID;

@Slf4j
@Component
public class JobSearchScheduler {
    private final JobLauncher jobLauncher;
    private final Job jobSearchJob;

    public JobSearchScheduler(@Qualifier("jobSearchLauncher") JobLauncher jobLauncher,
                              Job jobSearchJob) {
        this.jobLauncher = jobLauncher;
        this.jobSearchJob = jobSearchJob;
    }

    @Value("${job-search.query}")
    private String defaultSearchQuery;

    @Scheduled(cron = "${job-search.schedule}")
    public void runDaily() {
        runNow(defaultSearchQuery, 20);
    }

    public JobExecution runNow() {
        return runNow(defaultSearchQuery, 20);
    }

    public JobExecution runNow(String searchQuery) {
        return runNow(searchQuery, 20);
    }

    public JobExecution runNow(String searchQuery, int maxResults) {
        try {
            String effectiveQuery = searchQuery == null || searchQuery.isBlank()
                    ? defaultSearchQuery : searchQuery.trim();
            return jobLauncher.run(jobSearchJob, new JobParametersBuilder()
                    .addString("runId", UUID.randomUUID().toString())
                    .addString("searchQuery", effectiveQuery)
                    .addLong("maxResults", (long) Math.max(10, Math.min(50, maxResults)))
                    .toJobParameters());
        } catch (Exception ex) {
            log.error("Dallas lead job search batch failed", ex);
            throw new IllegalStateException("Unable to trigger Dallas lead job search batch", ex);
        }
    }
}
