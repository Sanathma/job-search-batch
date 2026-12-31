package com.jobsearch.job;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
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
