package app.syedtalha.codebaseanalysis.service;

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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class AnalysisOrchestrator {

    private static final Logger logger = LoggerFactory.getLogger(AnalysisOrchestrator.class);
    private static final int CHUNK_TOKEN_LIMIT = 4000;
    private static final int MAX_OVERVIEW_CHARS = 20000;

    private final CodebaseReader reader;
    private final PromptLoader promptLoader;
    private final OpenAiStructuredAdapter adapter;
    private final TokenChunker chunker;

    public AnalysisOrchestrator(CodebaseReader reader, PromptLoader promptLoader, OpenAiStructuredAdapter adapter) {
        this.reader = reader;
        this.promptLoader = promptLoader;
        this.adapter = adapter;
        this.chunker = new TokenChunker(CHUNK_TOKEN_LIMIT);
    }

    public CodebaseAnalysis orchestrate(Path codebasePath) {
        logger.info("Starting analysis for codebase at: {}", codebasePath);
        try {
            // 1. Ingest
            logger.info("Scanning for Java files...");
            List<SourceFile> files = reader.scan(codebasePath);
            if (files.isEmpty()) {
                logger.error("No Java files found in {}", codebasePath);
                throw new RuntimeException("No Java files found in " + codebasePath);
            }
            logger.info("Found {} Java files.", files.size());

            // 2. Project Overview
            logger.info("Analyzing project overview...");
            CodebaseAnalysis overview = analyzeOverview(files);
            logger.info("Project overview analysis completed.");

            // 3. Class Analysis
            logger.info("Starting class-level analysis...");
            List<ClassReport> classReports = new ArrayList<>();
            int fileCount = 0;
            for (SourceFile file : files) {
                fileCount++;
                logger.info("Processing file {}/{}: {}", fileCount, files.size(), file.relativePath());
                List<CodeChunk> chunks = chunker.chunk(file);
                logger.debug("File {} split into {} chunks.", file.relativePath(), chunks.size());

                for (int i = 0; i < chunks.size(); i++) {
                    logger.debug("Analyzing chunk {}/{} for file {}", i + 1, chunks.size(), file.relativePath());
                    classReports.add(analyzeChunk(chunks.get(i)));
                }
            }
            logger.info("Class-level analysis completed. Generated {} reports.", classReports.size());

            // 4. Merge
            logger.info("Merging results...");
            return new CodebaseAnalysis(
                    overview.summary(),
                    classReports,
                    overview.uncertainty()
            );

        } catch (Exception e) {
            logger.error("Analysis failed: {}", e.getMessage(), e);
            throw new RuntimeException("Analysis failed: " + e.getMessage(), e);
        }
    }

    private CodebaseAnalysis analyzeOverview(List<SourceFile> files) {
        PromptDefinition prompt = promptLoader.getPrompt("overview")
                .orElseThrow(() -> {
                    logger.error("Prompt 'overview' not found");
                    return new IllegalStateException("Prompt 'overview' not found");
                });

        String fileListing = files.stream()
                .map(f -> "File: " + f.relativePath() + "\nPackage: " + (f.packageName() != null ? f.packageName() : "default"))
                .collect(Collectors.joining("\n\n"));

        // Truncate if too long to avoid context window issues
        if (fileListing.length() > MAX_OVERVIEW_CHARS) {
            logger.warn("File listing too long ({} chars). Truncating to {} chars.", fileListing.length(), MAX_OVERVIEW_CHARS);
            int lastNewline = fileListing.lastIndexOf('\n', MAX_OVERVIEW_CHARS);
            if (lastNewline > 0) {
                fileListing = fileListing.substring(0, lastNewline) + "\n... (truncated)";
            } else {
                fileListing = fileListing.substring(0, MAX_OVERVIEW_CHARS) + "\n... (truncated)";
            }
        }

        return adapter.generate(prompt, fileListing, CodebaseAnalysis.class);
    }

    private ClassReport analyzeChunk(CodeChunk chunk) {
        String content = chunk.content();
        logger.trace("Analyzing chunk content (length: {})", content.length());

        // Stage B: Summary
        logger.debug("Executing Stage B: Summary");
        PromptDefinition summaryPrompt = promptLoader.getPrompt("module-summary")
                .orElseThrow(() -> {
                    logger.error("Prompt 'module-summary' not found");
                    return new IllegalStateException("Prompt 'module-summary' not found");
                });
        ClassReport summaryReport = adapter.generate(summaryPrompt, content, ClassReport.class);

        // Stage C: Extraction
        logger.debug("Executing Stage C: Extraction");
        PromptDefinition extractionPrompt = promptLoader.getPrompt("method-extraction")
                .orElseThrow(() -> {
                    logger.error("Prompt 'method-extraction' not found");
                    return new IllegalStateException("Prompt 'method-extraction' not found");
                });
        ClassReport extractionReport = adapter.generate(extractionPrompt, content, ClassReport.class);

        // Stage D: Complexity
        logger.debug("Executing Stage D: Complexity");
        PromptDefinition complexityPrompt = promptLoader.getPrompt("complexity")
                .orElseThrow(() -> {
                    logger.error("Prompt 'complexity' not found");
                    return new IllegalStateException("Prompt 'complexity' not found");
                });
        ClassReport complexityReport = adapter.generate(complexityPrompt, content, ClassReport.class);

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

        if (isUncertain) {
            logger.warn("Uncertainty detected in analysis: {}", reason);
        }

        Uncertainty mergedUncertainty = new Uncertainty(isUncertain, reason.toString().trim());

        return new ClassReport(
                summary.className(),
                finalPurpose,
                fields,
                methods,
                mergedUncertainty
        );
    }
}
