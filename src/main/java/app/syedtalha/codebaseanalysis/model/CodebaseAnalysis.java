package app.syedtalha.codebaseanalysis.model;

import java.util.List;

/**
 * Represents the top-level analysis of the codebase.
 *
 * @param summary     A high-level summary of the codebase.
 * @param classes     A list of analyzed classes.
 * @param uncertainty Uncertainty information about the overall analysis.
 */
public record CodebaseAnalysis(
        String summary,
        List<ClassReport> classes,
        Uncertainty uncertainty
) {
}