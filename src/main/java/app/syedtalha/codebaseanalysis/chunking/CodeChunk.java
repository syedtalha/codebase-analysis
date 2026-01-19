package app.syedtalha.codebaseanalysis.chunking;

import java.nio.file.Path;

/**
 * Represents a chunk of code derived from a source file.
 *
 * @param sourcePath The path of the original source file.
 * @param index      The zero-based index of this chunk within the file.
 * @param content    The raw text content of the chunk.
 */
public record CodeChunk(
        Path sourcePath,
        int index,
        String content
) {
}
