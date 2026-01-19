package app.syedtalha.codebaseanalysis.model;

public record ProgressReport(
        long jobExecutionId,
        String status,
        int totalFiles,
        int completedFiles,
        double progressPercentage
) {}
