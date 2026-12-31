package com.jobsearch.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AiConfig {

    /**
     * ChatClient is the high-level Spring AI fluent API.
     * It wraps OllamaChatModel (auto-configured via application.yml).
     *
     * The system prompt bakes in a persistent persona so every call
     * automatically gets the "expert Java test engineer" context.
     */
    @Bean
    public ChatClient chatClient(OllamaChatModel ollamaChatModel) {
        return ChatClient.builder(ollamaChatModel)
                .defaultSystem("""
                        You are a job-market analyst. Extract and summarize job listings
                        accurately, recognizing that requirement sections use different
                        headings. Use only supplied facts and do not invent missing details.
                        Follow the requested output format exactly.
                        """)
                .build();
    }
}
