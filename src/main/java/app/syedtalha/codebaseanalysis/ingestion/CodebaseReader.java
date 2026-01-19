package app.syedtalha.codebaseanalysis.ingestion;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Responsible for reading source files from a local directory.
 * Scans recursively and extracts content and metadata.
 */
@Component
public class CodebaseReader {

    private static final Pattern PACKAGE_PATTERN = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;", Pattern.MULTILINE);

    /**
     * Scans the given root path for Java source files.
     *
     * @param rootPath The absolute path to the root of the codebase to scan.
     * @return A list of SourceFile objects representing the found Java files.
     * @throws IOException If an I/O error occurs during scanning or reading.
     */
    public List<SourceFile> scan(Path rootPath) throws IOException {
        if (!Files.exists(rootPath) || !Files.isDirectory(rootPath)) {
            throw new IllegalArgumentException("Root path must be a valid directory: " + rootPath);
        }

        try (Stream<Path> paths = Files.walk(rootPath)) {
            return paths
                    .filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".java"))
                    .map(path -> readSourceFile(rootPath, path))
                    .toList();
        }
    }

    /**
     * Reads a single source file.
     *
     * @param root The root directory of the codebase.
     * @param file The absolute path to the file to read.
     * @return The SourceFile object.
     */
    public SourceFile readSourceFile(Path root, Path file) {
        try {
            String content = Files.readString(file);
            String packageName = extractPackageName(content).orElse(null);
            Path relativePath = root.relativize(file);

            return new SourceFile(
                    relativePath,
                    file.getFileName().toString(),
                    packageName,
                    content
            );
        } catch (IOException e) {
            throw new RuntimeException("Failed to read file: " + file, e);
        }
    }

    private Optional<String> extractPackageName(String content) {
        Matcher matcher = PACKAGE_PATTERN.matcher(content);
        if (matcher.find()) {
            return Optional.of(matcher.group(1));
        }
        return Optional.empty();
    }
}
