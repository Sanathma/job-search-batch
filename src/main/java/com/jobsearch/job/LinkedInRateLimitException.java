package com.jobsearch.job;

class LinkedInRateLimitException extends RuntimeException {
    LinkedInRateLimitException() {
        super("LinkedIn is limiting requests (HTTP 429)");
    }
}
