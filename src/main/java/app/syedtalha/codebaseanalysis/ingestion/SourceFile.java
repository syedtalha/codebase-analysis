package app.syedtalha.codebaseanalysis.ingestion;

import java.nio.file.Path;

/**
 * Represents a single source file read from the codebase.
 *
 * @param relativePath The path of the file relative to the scanned root.
 * @param fileName     The name of the file.
 * @param packageName  The Java package name, if successfully determined.
 * @param content      The raw text content of the file.
 */
public record SourceFile(
        Path relativePath,
        String fileName,
        String packageName,
        String content
) {
}