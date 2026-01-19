package app.syedtalha.codebaseanalysis.model;

/**
 * Represents a situation where the analysis model is uncertain.
 *
 * @param isUncertain      Indicates if there is uncertainty.
 * @param uncertaintyReason A description of why the model is uncertain.
 */
public record Uncertainty(
        boolean isUncertain,
        String uncertaintyReason
) {
}