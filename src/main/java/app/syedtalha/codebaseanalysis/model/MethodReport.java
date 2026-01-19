package app.syedtalha.codebaseanalysis.model;

import java.util.List;

/**
 * Represents the analysis of a single method.
 *
 * @param name        The name of the method.
 * @param returnType  The return type of the method.
 * @param parameters  A list of parameter types and names.
 * @param description A description of what the method does.
 * @param uncertainty Uncertainty information about this method.
 */
public record MethodReport(
        String name,
        String returnType,
        List<String> parameters,
        String description,
        Uncertainty uncertainty
) {
}