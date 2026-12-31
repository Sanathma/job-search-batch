package com.jobsearch.job;

import lombok.RequiredArgsConstructor;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.batch.core.launch.support.TaskExecutorJobLauncher;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.repeat.RepeatStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration
@RequiredArgsConstructor
public class JobSearchBatchConfig {
    private final JobSearchService searchService;

    @Bean
    public ThreadPoolTaskExecutor jobSearchExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(10);
        executor.setThreadNamePrefix("job-search-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        return executor;
    }

    @Bean
    public JobLauncher jobSearchLauncher(JobRepository jobRepository, ThreadPoolTaskExecutor jobSearchExecutor)
            throws Exception {
        TaskExecutorJobLauncher launcher = new TaskExecutorJobLauncher();
        launcher.setJobRepository(jobRepository);
        launcher.setTaskExecutor(jobSearchExecutor);
        launcher.afterPropertiesSet();
        return launcher;
    }

    @Bean
    public Job jobSearchJob(JobRepository jobRepository, Step jobSearchStep) {
        return new JobBuilder("jobSearchJob", jobRepository)
                .start(jobSearchStep).build();
    }

    @Bean
    public Step jobSearchStep(JobRepository jobRepository,
                                  PlatformTransactionManager transactionManager) {
        Tasklet tasklet = (contribution, chunkContext) -> {
            Object parameter = chunkContext.getStepContext()
                    .getJobParameters().get("searchQuery");
            String searchQuery = parameter == null ? null : String.valueOf(parameter);
            Object maxParameter = chunkContext.getStepContext().getJobParameters().get("maxResults");
            int maxResults = maxParameter == null ? 20 : Integer.parseInt(String.valueOf(maxParameter));
            Long executionId = chunkContext.getStepContext().getStepExecution()
                    .getJobExecutionId();
            searchService.searchAndSaveForExecution(searchQuery, maxResults, executionId);
            return RepeatStatus.FINISHED;
        };
        return new StepBuilder("jobSearchStep", jobRepository)
                .tasklet(tasklet, transactionManager).build();
    }
}
