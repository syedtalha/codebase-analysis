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
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.item.ExecutionContext;
import org.springframework.batch.repeat.RepeatStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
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

    public AnalysisJobConfig(JobRepository jobRepository,
                             PlatformTransactionManager transactionManager,
                             CodebaseReader reader,
                             PromptLoader promptLoader,
                             OpenAiStructuredAdapter adapter,
                             ObjectMapper objectMapper) {
        this.jobRepository = jobRepository;
        this.transactionManager = transactionManager;
        this.reader = reader;
        this.promptLoader = promptLoader;
        this.adapter = adapter;
        this.objectMapper = objectMapper;
    }

    @Bean
    public Job analysisJob() {
        return new JobBuilder("analysisJob", jobRepository)
                .start(ingestionStep())
                .next(overviewAnalysisStep())
                .next(classAnalysisStep())
                .next(aggregationStep())
                .build();
    }

    @Bean
    public Step ingestionStep() {
        return new StepBuilder("ingestionStep", jobRepository)
                .tasklet(new IngestionTasklet(reader, objectMapper), transactionManager)
                .build();
    }

    @Bean
    public Step overviewAnalysisStep() {
        return new StepBuilder("overviewAnalysisStep", jobRepository)
                .tasklet(new OverviewAnalysisTasklet(reader, promptLoader, adapter, objectMapper), transactionManager)
                .build();
    }

    @Bean
    public Step classAnalysisStep() {
        return new StepBuilder("classAnalysisStep", jobRepository)
                .tasklet(new ClassAnalysisTasklet(reader, promptLoader, adapter, objectMapper), transactionManager)
                .build();
    }

    @Bean
    public Step aggregationStep() {
        return new StepBuilder("aggregationStep", jobRepository)
                .tasklet(new AggregationTasklet(objectMapper), transactionManager)
                .build();
    }

    // --- Tasklets ---

    public static class IngestionTasklet implements Tasklet {
        private final CodebaseReader reader;
        private final ObjectMapper objectMapper;

        public IngestionTasklet(CodebaseReader reader, ObjectMapper objectMapper) {
            this.reader = reader;
            this.objectMapper = objectMapper;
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

    public static class ClassAnalysisTasklet implements Tasklet {
        private final CodebaseReader reader;
        private final PromptLoader promptLoader;
        private final OpenAiStructuredAdapter adapter;
        private final TokenChunker chunker;
        private final ObjectMapper objectMapper;

        public ClassAnalysisTasklet(CodebaseReader reader, PromptLoader promptLoader, OpenAiStructuredAdapter adapter, ObjectMapper objectMapper) {
            this.reader = reader;
            this.promptLoader = promptLoader;
            this.adapter = adapter;
            this.chunker = new TokenChunker(CHUNK_TOKEN_LIMIT);
            this.objectMapper = objectMapper;
        }

        @Override
        public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) throws Exception {
            ExecutionContext jobContext = chunkContext.getStepContext().getStepExecution().getJobExecution().getExecutionContext();
            
            String codebasePathStr = (String) chunkContext.getStepContext().getJobParameters().get("codebasePath");
            Path codebasePath = Path.of(codebasePathStr);
            
            logger.info("Step 3/4: Class Analysis - Re-scanning files...");
            List<SourceFile> files = reader.scan(codebasePath);

            logger.info("Step 3/4: Class Analysis - Starting analysis for {} files...", files.size());
            List<ClassReport> classReports = new ArrayList<>();

            int fileCount = 0;
            int totalFiles = files.size();

            for (SourceFile file : files) {
                fileCount++;
                logger.info("Step 3/4: Class Analysis - Processing file {}/{}: {}", fileCount, totalFiles, file.relativePath());
                
                List<CodeChunk> chunks = chunker.chunk(file);
                logger.debug("File {} split into {} chunks.", file.relativePath(), chunks.size());

                for (int i = 0; i < chunks.size(); i++) {
                    logger.debug("Analyzing chunk {}/{} for file {}", i + 1, chunks.size(), file.relativePath());
                    classReports.add(analyzeChunk(chunks.get(i)));
                }
            }
            
            logger.info("Step 3/4: Class Analysis - Completed. Generated {} class reports.", classReports.size());

            jobContext.put("classReports", objectMapper.writeValueAsString(classReports));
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

            return mergeReports(summaryReport, extractionReport, complexityReport);
        }

        private ClassReport mergeReports(ClassReport summary, ClassReport extraction, ClassReport complexity) {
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
    }

    public static class AggregationTasklet implements Tasklet {
        private final ObjectMapper objectMapper;

        public AggregationTasklet(ObjectMapper objectMapper) {
            this.objectMapper = objectMapper;
        }

        @Override
        public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) throws Exception {
            ExecutionContext jobContext = chunkContext.getStepContext().getStepExecution().getJobExecution().getExecutionContext();
            
            String overviewJson = (String) jobContext.get("overviewAnalysis");
            CodebaseAnalysis overview = objectMapper.readValue(overviewJson, CodebaseAnalysis.class);
            
            String classReportsJson = (String) jobContext.get("classReports");
            List<ClassReport> classReports = objectMapper.readValue(classReportsJson, new TypeReference<List<ClassReport>>() {});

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
