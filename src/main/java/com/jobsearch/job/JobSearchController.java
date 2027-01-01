package com.jobsearch.job;

import lombok.RequiredArgsConstructor;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/jobs")
class JobSearchController {
    private final JobSearchService searchService;
    private final JobSearchScheduler scheduler;
    private final JobExplorer jobExplorer;

    @PostMapping("/run")
    public ResponseEntity<JobRunResponse> run(
            @RequestBody(required = false) JobSearchRequest request,
            @RequestParam(name = "searchQuery", required = false) String searchQueryParam,
            @RequestParam(name = "maxResults", required = false) Integer maxResultsParam) {
        String searchQuery = request != null && request.searchQuery() != null
                ? request.searchQuery()
                : searchQueryParam;
        int maxResults = request != null && request.maxResults() != null
                ? request.maxResults()
                : maxResultsParam == null ? 20 : maxResultsParam;
        JobExecution execution = scheduler.runNow(searchQuery, maxResults);
        return ResponseEntity.accepted().body(new JobRunResponse(
                execution.getJobInstance().getId(),
                execution.getId(),
                execution.getStatus().name(),
                "Job search triggered for: " + (searchQuery == null || searchQuery.isBlank()
                        ? "Lead Software Engineer" : searchQuery.trim())));
    }

    public record JobSearchRequest(String searchQuery, Integer maxResults) {}

    public record JobRunResponse(Long jobInstanceId, Long executionId,
                                 String status, String message) {}

    public record JobRunStatus(Long executionId, String status, String message,
                               List<JobListing> listings) {}

    @GetMapping("/runs/{executionId}")
    public JobRunStatus getRun(@PathVariable Long executionId) {
        JobExecution execution = jobExplorer.getJobExecution(executionId);
        if (execution == null || !"jobSearchJob".equals(execution.getJobInstance().getJobName())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Search run not found");
        }
        return new JobRunStatus(executionId, execution.getStatus().name(),
                failureMessage(execution), searchService.getByExecutionId(executionId));
    }

    private static String failureMessage(JobExecution execution) {
        if (!execution.getStatus().isUnsuccessful()) {
            return null;
        }
        String details = execution.getExitStatus().getExitDescription();
        return details.contains(LinkedInRateLimitException.class.getSimpleName())
                ? "LinkedIn is temporarily limiting searches. Wait a while before trying again."
                : "The search failed.";
    }

    @GetMapping
    public List<JobListing> getListings(
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return searchService.getByDate(date == null ? LocalDate.now() : date);
    }
}
