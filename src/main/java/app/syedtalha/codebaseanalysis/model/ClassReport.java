package app.syedtalha.codebaseanalysis.model;

import java.util.List;

/**
 * Represents the analysis of a single class.
 *
 * @param className   The fully qualified name of the class.
 * @param purpose     The primary purpose of the class.
 * @param fields      A list of fields in the class.
 * @param methods     A list of methods in the class.
 * @param uncertainty Uncertainty information about this class.
 */
public record ClassReport(
        String className,
        String purpose,
        List<FieldReport> fields,
        List<MethodReport> methods,
        Uncertainty uncertainty
) {
}