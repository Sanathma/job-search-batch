package com.jobsearch.job;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

class JobSearchServiceTest {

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
