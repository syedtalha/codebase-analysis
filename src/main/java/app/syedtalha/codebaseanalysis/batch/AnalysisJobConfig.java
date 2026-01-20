package app.syedtalha.codebaseanalysis.batch;

import app.syedtalha.codebaseanalysis.chunking.CodeChunk;
import app.syedtalha.codebaseanalysis.chunking.TokenChunker;
import app.syedtalha.codebaseanalysis.ingestion.CodebaseReader;
import app.syedtalha.codebaseanalysis.ingestion.SourceFile;
import app.syedtalha.codebaseanalysis.llm.adapter.OpenAiStructuredAdapter;
import app.syedtalha.codebaseanalysis.llm.prompt.PromptDefinition;
import app.syedtalha.codebaseanalysis.llm.prompt.PromptLoader;
import app.syedtalha.codebaseanalysis.model.ClassReport;
import app.syedtalha.codebaseanalysis.model.CodebaseAnalysis;
import app.syedtalha.codebaseanalysis.model.FieldReport;
import app.syedtalha.codebaseanalysis.model.MethodReport;
import app.syedtalha.codebaseanalysis.model.Uncertainty;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.StepContribution;
import org.springframework.batch.core.configuration.annotation.EnableBatchProcessing;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.partition.support.Partitioner;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.item.ExecutionContext;
import org.springframework.batch.repeat.RepeatStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Configuration
public class AnalysisJobConfig {

    private static final Logger logger = LoggerFactory.getLogger(AnalysisJobConfig.class);
    private static final int CHUNK_TOKEN_LIMIT = 4000;
    private static final int MAX_OVERVIEW_CHARS = 20000;

    private final JobRepository jobRepository;
    private final PlatformTransactionManager transactionManager;
    private final CodebaseReader reader;
    private final PromptLoader promptLoader;
    private final OpenAiStructuredAdapter adapter;
    private final ObjectMapper objectMapper;
    private final ClassReportRepository classReportRepository;
    private final JobMetadataRepository jobMetadataRepository;

    @Value("${app.analysis.max-threads:10}")
    private int maxThreads;

    public AnalysisJobConfig(JobRepository jobRepository,
                             PlatformTransactionManager transactionManager,
                             CodebaseReader reader,
                             PromptLoader promptLoader,
                             OpenAiStructuredAdapter adapter,
                             ObjectMapper objectMapper,
                             ClassReportRepository classReportRepository,
                             JobMetadataRepository jobMetadataRepository) {
        this.jobRepository = jobRepository;
        this.transactionManager = transactionManager;
        this.reader = reader;
        this.promptLoader = promptLoader;
        this.adapter = adapter;
        this.objectMapper = objectMapper;
        this.classReportRepository = classReportRepository;
        this.jobMetadataRepository = jobMetadataRepository;
    }

    @Bean
    public Job analysisJob() {
        return new JobBuilder("analysisJob", jobRepository)
                .start(ingestionStep())
                .next(overviewAnalysisStep())
                .next(classAnalysisPartitionStep())
                .next(aggregationStep())
                .build();
    }

    @Bean
    public Step ingestionStep() {
        return new StepBuilder("ingestionStep", jobRepository)
                .tasklet(new IngestionTasklet(reader, objectMapper, jobMetadataRepository), transactionManager)
                .build();
    }

    @Bean
    public Step overviewAnalysisStep() {
        return new StepBuilder("overviewAnalysisStep", jobRepository)
                .tasklet(new OverviewAnalysisTasklet(reader, promptLoader, adapter, objectMapper), transactionManager)
                .build();
    }

    @Bean
    public Step classAnalysisPartitionStep() {
        return new StepBuilder("classAnalysisPartitionStep", jobRepository)
                .partitioner("classAnalysisWorkerStep", classAnalysisPartitioner(null, null))
                .step(classAnalysisWorkerStep())
                .taskExecutor(analysisTaskExecutor())
                .gridSize(maxThreads)
                .build();
    }

    @Bean
    public Step classAnalysisWorkerStep() {
        return new StepBuilder("classAnalysisWorkerStep", jobRepository)
                .tasklet(new ClassAnalysisWorkerTasklet(reader, promptLoader, adapter, classReportRepository, jobMetadataRepository), transactionManager)
                .build();
    }

    @Bean
    public Step aggregationStep() {
        return new StepBuilder("aggregationStep", jobRepository)
                .tasklet(new AggregationTasklet(objectMapper, classReportRepository), transactionManager)
                .build();
    }

    @Bean
    public TaskExecutor analysisTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(maxThreads);
        executor.setMaxPoolSize(maxThreads);
        executor.setThreadNamePrefix("analysis-worker-");
        executor.initialize();
        return executor;
    }

    @Bean
    @org.springframework.batch.core.configuration.annotation.StepScope
    public Partitioner classAnalysisPartitioner(@Value("#{jobParameters['codebasePath']}") String codebasePathStr,
                                                @Value("#{jobExecutionContext['sourceFilePaths']}") String sourceFilePathsJson) {
        return gridSize -> {
            try {
                List<String> filePaths = objectMapper.readValue(sourceFilePathsJson, new TypeReference<List<String>>() {});
                Map<String, ExecutionContext> partitions = new HashMap<>();
                for (int i = 0; i < filePaths.size(); i++) {
                    ExecutionContext context = new ExecutionContext();
                    context.putString("filePath", filePaths.get(i));
                    context.putString("codebasePath", codebasePathStr);
                    partitions.put("partition-" + i, context);
                }
                return partitions;
            } catch (Exception e) {
                throw new RuntimeException("Failed to partition", e);
            }
        };
    }

    // --- Tasklets & Partitioner ---

    public static class IngestionTasklet implements Tasklet {
        private final CodebaseReader reader;
        private final ObjectMapper objectMapper;
        private final JobMetadataRepository jobMetadataRepository;

        public IngestionTasklet(CodebaseReader reader, ObjectMapper objectMapper, JobMetadataRepository jobMetadataRepository) {
            this.reader = reader;
            this.objectMapper = objectMapper;
            this.jobMetadataRepository = jobMetadataRepository;
        }

        @Override
        public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) throws Exception {
            String codebasePathStr = (String) chunkContext.getStepContext().getJobParameters().get("codebasePath");
            if (codebasePathStr == null) {
                throw new IllegalArgumentException("Job parameter 'codebasePath' is required.");
            }
            Path codebasePath = Path.of(codebasePathStr);

            logger.info("Step 1/4: Ingestion - Scanning for Java files in: {}", codebasePath);
            List<SourceFile> files = reader.scan(codebasePath);
            if (files.isEmpty()) {
                throw new RuntimeException("No Java files found in " + codebasePath);
            }
            logger.info("Step 1/4: Ingestion - Found {} Java files.", files.size());

            // Store only relative paths to save ExecutionContext space
            List<String> relativePaths = files.stream()
                    .map(f -> f.relativePath().toString())
                    .collect(Collectors.toList());

            String pathsJson = objectMapper.writeValueAsString(relativePaths);
            chunkContext.getStepContext().getStepExecution().getJobExecution().getExecutionContext().put("sourceFilePaths", pathsJson);

            // Persist total file count for progress tracking
            long jobExecutionId = chunkContext.getStepContext().getStepExecution().getJobExecution().getId();
            jobMetadataRepository.saveTotalFiles(jobExecutionId, files.size());

            return RepeatStatus.FINISHED;
        }
    }

    public static class OverviewAnalysisTasklet implements Tasklet {
        private final CodebaseReader reader;
        private final PromptLoader promptLoader;
        private final OpenAiStructuredAdapter adapter;
        private final ObjectMapper objectMapper;

        public OverviewAnalysisTasklet(CodebaseReader reader, PromptLoader promptLoader, OpenAiStructuredAdapter adapter, ObjectMapper objectMapper) {
            this.reader = reader;
            this.promptLoader = promptLoader;
            this.adapter = adapter;
            this.objectMapper = objectMapper;
        }

        @Override
        public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) throws Exception {
            ExecutionContext jobContext = chunkContext.getStepContext().getStepExecution().getJobExecution().getExecutionContext();
            String pathsJson = (String) jobContext.get("sourceFilePaths");
            List<String> relativePaths = objectMapper.readValue(pathsJson, new TypeReference<List<String>>() {});
            
            String codebasePathStr = (String) chunkContext.getStepContext().getJobParameters().get("codebasePath");
            Path codebasePath = Path.of(codebasePathStr);

            logger.info("Step 2/4: Overview - Re-reading {} files for overview analysis...", relativePaths.size());
            // Re-read files
            List<SourceFile> files = reader.scan(codebasePath);

            logger.info("Step 2/4: Overview - Generating project overview using LLM...");
            PromptDefinition prompt = promptLoader.getPrompt("overview")
                    .orElseThrow(() -> new IllegalStateException("Prompt 'overview' not found"));

            String fileListing = files.stream()
                    .map(f -> "File: " + f.relativePath() + "\nPackage: " + (f.packageName() != null ? f.packageName() : "default"))
                    .collect(Collectors.joining("\n\n"));

            if (fileListing.length() > MAX_OVERVIEW_CHARS) {
                logger.warn("Step 2/4: Overview - File listing too long ({} chars). Truncating.", fileListing.length());
                fileListing = fileListing.substring(0, MAX_OVERVIEW_CHARS) + "\n... (truncated)";
            }

            CodebaseAnalysis overview = adapter.generate(prompt, fileListing, CodebaseAnalysis.class);
            logger.info("Step 2/4: Overview - Analysis completed.");
            
            jobContext.put("overviewAnalysis", objectMapper.writeValueAsString(overview));
            
            return RepeatStatus.FINISHED;
        }
    }

    public static class ClassAnalysisWorkerTasklet implements Tasklet {
        private final CodebaseReader reader;
        private final PromptLoader promptLoader;
        private final OpenAiStructuredAdapter adapter;
        private final TokenChunker chunker;
        private final ClassReportRepository repository;
        private final JobMetadataRepository jobMetadataRepository;

        public ClassAnalysisWorkerTasklet(CodebaseReader reader, PromptLoader promptLoader, OpenAiStructuredAdapter adapter, ClassReportRepository repository, JobMetadataRepository jobMetadataRepository) {
            this.reader = reader;
            this.promptLoader = promptLoader;
            this.adapter = adapter;
            this.chunker = new TokenChunker(CHUNK_TOKEN_LIMIT);
            this.repository = repository;
            this.jobMetadataRepository = jobMetadataRepository;
        }

        @Override
        public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) throws Exception {
            Map<String, Object> stepContext = chunkContext.getStepContext().getStepExecutionContext();
            String filePathStr = (String) stepContext.get("filePath");
            String codebasePathStr = (String) stepContext.get("codebasePath");
            
            long jobExecutionId = chunkContext.getStepContext().getStepExecution().getJobExecution().getId();

            // Check if already processed (restartability)
            if (repository.exists(jobExecutionId, filePathStr)) {
                logger.info("Skipping already processed file: {}", filePathStr);
                return RepeatStatus.FINISHED;
            }

            Path codebasePath = Path.of(codebasePathStr);
            Path filePath = Path.of(filePathStr);
            Path fullPath = codebasePath.resolve(filePath);
            
            SourceFile sourceFile = reader.readSourceFile(codebasePath, fullPath);

            logger.info("Analyzing file: {}", filePath);
            
            List<CodeChunk> chunks = chunker.chunk(sourceFile);
            List<ClassReport> reports = new ArrayList<>();
            
            for (CodeChunk chunk : chunks) {
                reports.add(analyzeChunk(chunk));
            }
            
            // Merge reports if multiple chunks
            ClassReport finalReport;
            if (reports.size() == 1) {
                finalReport = reports.get(0);
            } else {
                finalReport = mergeReports(reports);
            }
            
            // Persist result
            repository.save(jobExecutionId, filePathStr, finalReport);
            
            // Log progress
            int completed = repository.countByJobExecutionId(jobExecutionId);
            int total = jobMetadataRepository.getTotalFiles(jobExecutionId).orElse(0);
            if (total > 0) {
                double percent = ((double) completed / total) * 100.0;
                logger.info("Progress: {}/{} files completed ({:.1f}%)", completed, total, percent);
            }
            
            return RepeatStatus.FINISHED;
        }

        private ClassReport analyzeChunk(CodeChunk chunk) {
            PromptDefinition summaryPrompt = promptLoader.getPrompt("module-summary")
                    .orElseThrow(() -> new IllegalStateException("Prompt 'module-summary' not found"));
            ClassReport summaryReport = adapter.generate(summaryPrompt, chunk.content(), ClassReport.class);

            PromptDefinition extractionPrompt = promptLoader.getPrompt("method-extraction")
                    .orElseThrow(() -> new IllegalStateException("Prompt 'method-extraction' not found"));
            ClassReport extractionReport = adapter.generate(extractionPrompt, chunk.content(), ClassReport.class);

            PromptDefinition complexityPrompt = promptLoader.getPrompt("complexity")
                    .orElseThrow(() -> new IllegalStateException("Prompt 'complexity' not found"));
            ClassReport complexityReport = adapter.generate(complexityPrompt, chunk.content(), ClassReport.class);

            return mergeChunkReports(summaryReport, extractionReport, complexityReport);
        }

        private ClassReport mergeChunkReports(ClassReport summary, ClassReport extraction, ClassReport complexity) {
            String finalPurpose = summary.purpose();
            if (finalPurpose == null || finalPurpose.isEmpty()) {
                finalPurpose = extraction.purpose();
            }

            List<FieldReport> fields = extraction.fields() != null ? extraction.fields() : List.of();
            List<MethodReport> methods = extraction.methods() != null ? extraction.methods() : List.of();

            boolean isUncertain = summary.uncertainty().isUncertain()
                    || extraction.uncertainty().isUncertain()
                    || complexity.uncertainty().isUncertain();

            StringBuilder reason = new StringBuilder();
            if (summary.uncertainty().isUncertain()) {
                reason.append("[Summary]: ").append(summary.uncertainty().uncertaintyReason()).append(" ");
            }
            if (extraction.uncertainty().isUncertain()) {
                reason.append("[Extraction]: ").append(extraction.uncertainty().uncertaintyReason()).append(" ");
            }
            if (complexity.uncertainty().isUncertain()) {
                reason.append("[Complexity]: ").append(complexity.uncertainty().uncertaintyReason()).append(" ");
            }

            return new ClassReport(
                    summary.className(),
                    finalPurpose,
                    fields,
                    methods,
                    new Uncertainty(isUncertain, reason.toString().trim())
            );
        }
        
        private ClassReport mergeReports(List<ClassReport> reports) {
            // Simple merge strategy for multiple chunks of the same file
            // In reality, this might need to be smarter, but for now we concatenate/union
            
            String className = reports.get(0).className();
            StringBuilder purpose = new StringBuilder();
            List<FieldReport> fields = new ArrayList<>();
            List<MethodReport> methods = new ArrayList<>();
            boolean isUncertain = false;
            StringBuilder uncertaintyReason = new StringBuilder();
            
            for (ClassReport r : reports) {
                if (r.purpose() != null) purpose.append(r.purpose()).append(" ");
                if (r.fields() != null) fields.addAll(r.fields());
                if (r.methods() != null) methods.addAll(r.methods());
                if (r.uncertainty().isUncertain()) {
                    isUncertain = true;
                    uncertaintyReason.append(r.uncertainty().uncertaintyReason()).append(" ");
                }
            }
            
            return new ClassReport(
                    className,
                    purpose.toString().trim(),
                    fields,
                    methods,
                    new Uncertainty(isUncertain, uncertaintyReason.toString().trim())
            );
        }
    }

    public static class AggregationTasklet implements Tasklet {
        private final ObjectMapper objectMapper;
        private final ClassReportRepository repository;

        public AggregationTasklet(ObjectMapper objectMapper, ClassReportRepository repository) {
            this.objectMapper = objectMapper;
            this.repository = repository;
        }

        @Override
        public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) throws Exception {
            ExecutionContext jobContext = chunkContext.getStepContext().getStepExecution().getJobExecution().getExecutionContext();
            long jobExecutionId = chunkContext.getStepContext().getStepExecution().getJobExecution().getId();
            
            String overviewJson = (String) jobContext.get("overviewAnalysis");
            CodebaseAnalysis overview = objectMapper.readValue(overviewJson, CodebaseAnalysis.class);
            
            // Retrieve all class reports from DB
            List<ClassReport> classReports = repository.findAllByJobExecutionId(jobExecutionId);

            logger.info("Step 4/4: Aggregation - Merging {} class reports with overview...", classReports.size());

            CodebaseAnalysis finalAnalysis = new CodebaseAnalysis(
                    overview.summary(),
                    classReports,
                    overview.uncertainty()
            );

            // Store final result in context
            jobContext.put("finalAnalysis", objectMapper.writeValueAsString(finalAnalysis));
            logger.info("Step 4/4: Aggregation - Analysis complete.");

            return RepeatStatus.FINISHED;
        }
    }
}
