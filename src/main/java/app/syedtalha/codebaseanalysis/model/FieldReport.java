package app.syedtalha.codebaseanalysis.model;

/**
 * Represents the analysis of a single field.
 *
 * @param name        The name of the field.
 * @param type        The type of the field.
 * @param description A description of the field's purpose.
 * @param uncertainty Uncertainty information about this field.
 */
public record FieldReport(
        String name,
        String type,
        String description,
        Uncertainty uncertainty
) {
}