package com.jobsearch.job;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.test.util.ReflectionTestUtils;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JobSearchServiceTest {

    @Test
    void dateResultsDoNotMixSearchRuns() {
        JobListingRepository repository = mock(JobListingRepository.class);
        JobSearchService service = new JobSearchService(mock(ChatClient.class), repository,
                mock(JobListingWriter.class), new ObjectMapper());
        LocalDate date = LocalDate.now();
        JobListing recent = new JobListing(date, "Recent", "https://example.com/1", Map.of());
        recent.setExecutionId(2L);
        when(repository.findFirstBySearchDateOrderByCreatedAtDescIdDesc(date))
                .thenReturn(Optional.of(recent));
        when(repository.findByExecutionIdOrderByCreatedAtDesc(2L)).thenReturn(List.of(recent));

        assertEquals(List.of(recent), service.getByDate(date));
    }

    @Test
    void keepsListingsFoundBeforeRateLimitAndStopsRequesting() {
        List<String> requests = new ArrayList<>();
        JobListingWriter writer = mock(JobListingWriter.class);
        JobSearchService service = serviceWithPages(writer, requests, 1);

        service.searchAndSaveForExecution("Engineer", 10, 5L);

        verify(writer, times(10)).save(any());
        // One good page, the limited page, then a single limited detail request.
        assertEquals(3, requests.size());
    }

    @Test
    void reportsRateLimitWhenNothingWasFound() {
        JobListingWriter writer = mock(JobListingWriter.class);
        JobSearchService service = serviceWithPages(writer, new ArrayList<>(), 0);

        assertThrows(LinkedInRateLimitException.class,
                () -> service.searchAndSaveForExecution("Engineer", 10, 5L));
        verify(writer, never()).save(any());
    }

    @Test
    void fetchesDetailsOnlyForSelectedListings() {
        List<String> requests = new ArrayList<>();
        JobSearchService service = serviceWithPages(mock(JobListingWriter.class), requests, 1000);

        service.searchAndSaveForExecution("Engineer", 10, 5L);

        assertEquals(10, requests.stream().filter(url -> url.contains("/jobPosting/")).count());
    }

    private static JobSearchService serviceWithPages(JobListingWriter writer, List<String> requests,
                                                     int allowedRequests) {
        JobSearchService service = new JobSearchService(mock(ChatClient.class),
                mock(JobListingRepository.class), writer, new ObjectMapper()) {
            @Override
            String fetchPage(String url) {
                requests.add(url);
                if (requests.size() > allowedRequests) throw new LinkedInRateLimitException();
                if (url.contains("/jobPosting/")) return "";
                StringBuilder html = new StringBuilder();
                for (int i = 0; i < 10; i++) {
                    html.append("<li><div class=\"base-card\"><a class=\"base-card__full-link\" href=\"")
                            .append("https://www.linkedin.com/jobs/view/engineer-at-acme-")
                            .append(requests.size() * 100 + i).append("\"></a>")
                            .append("<h3 class=\"base-search-card__title\">Engineer</h3>")
                            .append("<h4 class=\"base-search-card__subtitle\">Acme</h4>")
                            .append("<span class=\"job-search-card__location\">Dallas, TX</span></div></li>");
                }
                return html.toString();
            }
        };
        ReflectionTestUtils.setField(service, "candidateMultiplier", 6);
        return service;
    }

    @Test
    void extractsRequirementsFromAlternateHeadings() {
        List<String> minimumRequirements = JobSearchService.extractRequirementItems(
                "Minimum Requirements: 5+ years of software engineering experience; "
                        + "Bachelor's degree in computer science. Responsibilities: Lead a team.");
        List<String> whatYouBring = JobSearchService.extractRequirementItems(
                "What You'll Bring: Experience building distributed systems; "
                        + "Strong Java skills. Benefits: Medical coverage.");

        assertTrue(minimumRequirements.contains("5+ years of software engineering experience"));
        assertTrue(minimumRequirements.contains("Bachelor's degree in computer science."));
        assertTrue(whatYouBring.contains("Experience building distributed systems"));
        assertTrue(whatYouBring.contains("Strong Java skills."));
    }
}
