package app.syedtalha.codebaseanalysis.controller;

import app.syedtalha.codebaseanalysis.batch.ClassReportRepository;
import app.syedtalha.codebaseanalysis.model.ClassReport;
import app.syedtalha.codebaseanalysis.model.CodebaseAnalysis;
import app.syedtalha.codebaseanalysis.model.ProgressReport;
import app.syedtalha.codebaseanalysis.service.ProgressService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobInstance;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

@Controller
@RequestMapping("/")
public class AnalysisUiController {

    private static final Logger logger = LoggerFactory.getLogger(AnalysisUiController.class);

    private final JobLauncher jobLauncher;
    private final Job analysisJob;
    private final JobExplorer jobExplorer;
    private final ProgressService progressService;
    private final ObjectMapper objectMapper;
    private final ClassReportRepository classReportRepository;

    public AnalysisUiController(JobLauncher jobLauncher,
                                @Qualifier("analysisJob") Job analysisJob,
                                JobExplorer jobExplorer,
                                ProgressService progressService,
                                ObjectMapper objectMapper,
                                ClassReportRepository classReportRepository) {
        this.jobLauncher = jobLauncher;
        this.analysisJob = analysisJob;
        this.jobExplorer = jobExplorer;
        this.progressService = progressService;
        this.objectMapper = objectMapper;
        this.classReportRepository = classReportRepository;
    }

    @GetMapping
    public String index() {
        return "index";
    }

    @PostMapping("/analyze")
    public String startAnalysis(@RequestParam String path, Model model) {
        try {
            String runId = UUID.randomUUID().toString();
            Path absPath = Paths.get(path).toAbsolutePath();
            String codebaseId = String.valueOf(absPath.hashCode());

            JobParameters jobParameters = new JobParametersBuilder()
                    .addString("codebasePath", absPath.toString())
                    .addString("codebaseId", codebaseId)
                    .addString("runId", runId)
                    .addLong("timestamp", System.currentTimeMillis())
                    .toJobParameters();

            // Run job asynchronously
            CompletableFuture.runAsync(() -> {
                try {
                    jobLauncher.run(analysisJob, jobParameters);
                } catch (Exception e) {
                    logger.error("Failed to launch job", e);
                }
            });

            // Poll for the JobExecution to be created
            long startTime = System.currentTimeMillis();
            while (System.currentTimeMillis() - startTime < 5000) {
                List<JobInstance> instances = jobExplorer.findJobInstancesByJobName(analysisJob.getName(), 0, 10);
                
                for (JobInstance instance : instances) {
                    List<JobExecution> executions = jobExplorer.getJobExecutions(instance);
                    for (JobExecution execution : executions) {
                        if (runId.equals(execution.getJobParameters().getString("runId"))) {
                            return "redirect:/status/" + execution.getId();
                        }
                    }
                }
                try {
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }

            model.addAttribute("error", "Job started but could not retrieve status immediately. Please check logs.");
            return "index";

        } catch (Exception e) {
            model.addAttribute("error", "Failed to start analysis: " + e.getMessage());
            return "index";
        }
    }

    @GetMapping("/status/{id}")
    public String status(@PathVariable Long id, Model model) {
        Optional<ProgressReport> progress = progressService.getProgress(id);
        if (progress.isEmpty()) {
            return "redirect:/";
        }

        ProgressReport report = progress.get();
        model.addAttribute("progress", report);

        if ("COMPLETED".equals(report.status())) {
            return "redirect:/result/" + id;
        }

        return "status";
    }

    @GetMapping("/result/{id}")
    public String result(@PathVariable Long id, Model model) {
        JobExecution execution = jobExplorer.getJobExecution(id);
        if (execution == null) {
            return "redirect:/";
        }
        
        if (execution.getStatus() != BatchStatus.COMPLETED) {
            return "redirect:/status/" + id;
        }

        try {
            String finalAnalysisJson = execution.getExecutionContext().getString("finalAnalysis");
            if (finalAnalysisJson != null) {
                CodebaseAnalysis analysis = objectMapper.readValue(finalAnalysisJson, CodebaseAnalysis.class);
                model.addAttribute("analysis", analysis);
            } else {
                // Fallback if context is missing but DB has reports
                List<ClassReport> reports = classReportRepository.findAllByJobExecutionId(id);
                model.addAttribute("classReports", reports);
            }
        } catch (Exception e) {
            model.addAttribute("error", "Failed to load results: " + e.getMessage());
        }

        return "result";
    }
}
