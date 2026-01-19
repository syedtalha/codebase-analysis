package app.syedtalha.codebaseanalysis.service;

import app.syedtalha.codebaseanalysis.model.CodebaseAnalysis;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.stereotype.Service;

import java.nio.file.Path;

@Service
public class AnalysisOrchestrator {

    private static final Logger logger = LoggerFactory.getLogger(AnalysisOrchestrator.class);

    private final JobLauncher jobLauncher;
    private final Job analysisJob;
    private final ObjectMapper objectMapper;

    public AnalysisOrchestrator(JobLauncher jobLauncher, Job analysisJob, ObjectMapper objectMapper) {
        this.jobLauncher = jobLauncher;
        this.analysisJob = analysisJob;
        this.objectMapper = objectMapper;
    }

    public CodebaseAnalysis orchestrate(Path codebasePath) {
        logger.info("Starting analysis job for codebase at: {}", codebasePath);
        try {
            // Use codebase path hash as a unique identifier for the job instance
            // This ensures only one job instance exists per codebase path
            String codebaseId = String.valueOf(codebasePath.toAbsolutePath().hashCode());

            JobParameters jobParameters = new JobParametersBuilder()
                    .addString("codebasePath", codebasePath.toAbsolutePath().toString())
                    .addString("codebaseId", codebaseId)
                    .toJobParameters();

            JobExecution execution = jobLauncher.run(analysisJob, jobParameters);
            
            logger.info("Job execution status: {}", execution.getStatus());

            if (execution.getStatus().isUnsuccessful()) {
                throw new RuntimeException("Job failed with status: " + execution.getStatus());
            }

            // Retrieve result from ExecutionContext
            String finalAnalysisJson = execution.getExecutionContext().getString("finalAnalysis");
            if (finalAnalysisJson == null) {
                throw new RuntimeException("Job completed but no final analysis found in context.");
            }

            return objectMapper.readValue(finalAnalysisJson, CodebaseAnalysis.class);

        } catch (Exception e) {
            logger.error("Analysis job failed: {}", e.getMessage(), e);
            throw new RuntimeException("Analysis job failed: " + e.getMessage(), e);
        }
    }
}
