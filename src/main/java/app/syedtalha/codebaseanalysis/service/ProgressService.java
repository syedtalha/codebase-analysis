package app.syedtalha.codebaseanalysis.service;

import app.syedtalha.codebaseanalysis.batch.ClassReportRepository;
import app.syedtalha.codebaseanalysis.batch.JobMetadataRepository;
import app.syedtalha.codebaseanalysis.model.ProgressReport;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.stereotype.Service;

import java.util.Optional;

@Service
public class ProgressService {

    private final JobExplorer jobExplorer;
    private final JobMetadataRepository jobMetadataRepository;
    private final ClassReportRepository classReportRepository;

    public ProgressService(JobExplorer jobExplorer,
                           JobMetadataRepository jobMetadataRepository,
                           ClassReportRepository classReportRepository) {
        this.jobExplorer = jobExplorer;
        this.jobMetadataRepository = jobMetadataRepository;
        this.classReportRepository = classReportRepository;
    }

    public Optional<ProgressReport> getProgress(long jobExecutionId) {
        JobExecution jobExecution = jobExplorer.getJobExecution(jobExecutionId);
        if (jobExecution == null) {
            return Optional.empty();
        }

        int totalFiles = jobMetadataRepository.getTotalFiles(jobExecutionId).orElse(0);
        int completedFiles = classReportRepository.countByJobExecutionId(jobExecutionId);

        double percentage = 0.0;
        if (totalFiles > 0) {
            percentage = Math.min(100.0, ((double) completedFiles / totalFiles) * 100.0);
        }

        // If the job is completed successfully, ensure we report 100% if totalFiles matches
        if (jobExecution.getStatus() == BatchStatus.COMPLETED && totalFiles > 0 && completedFiles == totalFiles) {
            percentage = 100.0;
        }

        return Optional.of(new ProgressReport(
                jobExecutionId,
                jobExecution.getStatus().name(),
                totalFiles,
                completedFiles,
                percentage
        ));
    }
}
