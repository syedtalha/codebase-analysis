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
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class AnalysisOrchestrator {

    private final CodebaseReader reader;
    private final PromptLoader promptLoader;
    private final OpenAiStructuredAdapter adapter;
    private final TokenChunker chunker;

    public AnalysisOrchestrator(CodebaseReader reader, PromptLoader promptLoader, OpenAiStructuredAdapter adapter) {
        this.reader = reader;
        this.promptLoader = promptLoader;
        this.adapter = adapter;
        this.chunker = new TokenChunker(4000);
    }

    public CodebaseAnalysis orchestrate(Path codebasePath) {
        try {
            // 1. Ingest
            List<SourceFile> files = reader.scan(codebasePath);
            if (files.isEmpty()) {
                throw new RuntimeException("No Java files found in " + codebasePath);
            }

            // 2. Project Overview
            CodebaseAnalysis overview = analyzeOverview(files);

            // 3. Class Analysis
            List<ClassReport> classReports = new ArrayList<>();
            for (SourceFile file : files) {
                List<CodeChunk> chunks = chunker.chunk(file);
                for (CodeChunk chunk : chunks) {
                    classReports.add(analyzeChunk(chunk));
                }
            }

            // 4. Merge
            return new CodebaseAnalysis(
                    overview.summary(),
                    classReports,
                    overview.uncertainty()
            );

        } catch (Exception e) {
            throw new RuntimeException("Analysis failed: " + e.getMessage(), e);
        }
    }

    private CodebaseAnalysis analyzeOverview(List<SourceFile> files) {
        PromptDefinition prompt = promptLoader.getPrompt("overview")
                .orElseThrow(() -> new IllegalStateException("Prompt 'overview' not found"));

        String fileListing = files.stream()
                .map(f -> "File: " + f.relativePath() + "\nPackage: " + (f.packageName() != null ? f.packageName() : "default"))
                .collect(Collectors.joining("\n\n"));

        // Truncate if too long to avoid context window issues
        if (fileListing.length() > 20000) {
            fileListing = fileListing.substring(0, 20000) + "\n... (truncated)";
        }

        return adapter.generate(prompt, fileListing, CodebaseAnalysis.class);
    }

    private ClassReport analyzeChunk(CodeChunk chunk) {
        String content = chunk.content();

        // Stage B: Summary
        PromptDefinition summaryPrompt = promptLoader.getPrompt("module-summary")
                .orElseThrow(() -> new IllegalStateException("Prompt 'module-summary' not found"));
        ClassReport summaryReport = adapter.generate(summaryPrompt, content, ClassReport.class);

        // Stage C: Extraction
        PromptDefinition extractionPrompt = promptLoader.getPrompt("method-extraction")
                .orElseThrow(() -> new IllegalStateException("Prompt 'method-extraction' not found"));
        ClassReport extractionReport = adapter.generate(extractionPrompt, content, ClassReport.class);

        // Stage D: Complexity
        PromptDefinition complexityPrompt = promptLoader.getPrompt("complexity")
                .orElseThrow(() -> new IllegalStateException("Prompt 'complexity' not found"));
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
