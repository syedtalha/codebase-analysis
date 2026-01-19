package app.syedtalha.codebaseanalysis.chunking;

import app.syedtalha.codebaseanalysis.ingestion.SourceFile;
import java.util.ArrayList;
import java.util.List;

/**
 * Splits source files into token-limited chunks.
 * Strategy:
 * 1. Identify top-level structures (classes, interfaces) by tracking brace depth.
 * 2. Attempt to keep these structures intact within chunks.
 * 3. If a structure exceeds the token limit, fall back to line-based splitting.
 *
 * Token counting uses a heuristic: characters / 4.
 */
public class TokenChunker {

    private final int maxTokens;

    public TokenChunker(int maxTokens) {
        this.maxTokens = maxTokens;
    }

    public List<CodeChunk> chunk(SourceFile sourceFile) {
        String content = sourceFile.content();
        if (content == null || content.isEmpty()) {
            return List.of();
        }

        // 1. Fast path: Whole file fits
        if (estimateTokens(content) <= maxTokens) {
            return List.of(new CodeChunk(sourceFile.relativePath(), 0, content));
        }

        // 2. Split into logical blocks (Top-level classes/methods or loose lines)
        List<String> blocks = splitIntoBlocks(content);
        List<CodeChunk> chunks = new ArrayList<>();
        
        StringBuilder currentChunk = new StringBuilder();
        int currentTokens = 0;
        int chunkIndex = 0;

        for (String block : blocks) {
            int blockTokens = estimateTokens(block);

            // Case A: Block is huge (larger than maxTokens)
            if (blockTokens > maxTokens) {
                // Flush current chunk if any
                if (currentChunk.length() > 0) {
                    chunks.add(new CodeChunk(sourceFile.relativePath(), chunkIndex++, currentChunk.toString()));
                    currentChunk.setLength(0);
                    currentTokens = 0;
                }
                // Split the huge block by lines
                List<CodeChunk> subChunks = splitHugeBlock(sourceFile, block, chunkIndex);
                chunks.addAll(subChunks);
                chunkIndex += subChunks.size();
                continue;
            }

            // Case B: Block fits in current chunk
            if (currentTokens + blockTokens <= maxTokens) {
                currentChunk.append(block);
                currentTokens += blockTokens;
            } else {
                // Case C: Block fits in a new chunk, but not current one
                // Flush current
                if (currentChunk.length() > 0) {
                    chunks.add(new CodeChunk(sourceFile.relativePath(), chunkIndex++, currentChunk.toString()));
                }
                // Start new with this block
                currentChunk.setLength(0);
                currentChunk.append(block);
                currentTokens = blockTokens;
            }
        }

        // Flush remaining
        if (currentChunk.length() > 0) {
            chunks.add(new CodeChunk(sourceFile.relativePath(), chunkIndex++, currentChunk.toString()));
        }

        return chunks;
    }

    /**
     * Splits content into "blocks". A block is either:
     * - A top-level class/interface (from opening brace to closing brace at depth 0)
     * - A sequence of lines at depth 0 (imports, package, comments)
     */
    private List<String> splitIntoBlocks(String content) {
        List<String> blocks = new ArrayList<>();
        // Use -1 limit to keep trailing empty strings if any, though split behavior varies.
        // Better to just split by line and handle manually.
        String[] lines = content.split("\\R"); 
        StringBuilder currentBlock = new StringBuilder();
        
        int depth = 0;
        boolean inBlockComment = false;

        for (String line : lines) {
            String lineWithNewline = line + "\n";
            
            // Analyze depth change in this line
            int newDepth = depth;
            char[] chars = line.toCharArray();
            boolean inString = false;
            boolean inChar = false;
            
            for (int i = 0; i < chars.length; i++) {
                char c = chars[i];
                
                // Handle comments and strings to avoid false brace counting
                if (inBlockComment) {
                    if (c == '*' && i + 1 < chars.length && chars[i + 1] == '/') {
                        inBlockComment = false;
                        i++;
                    }
                    continue;
                }
                if (inString) {
                    if (c == '\\') i++; // skip escaped
                    else if (c == '"') inString = false;
                    continue;
                }
                if (inChar) {
                    if (c == '\\') i++;
                    else if (c == '\'') inChar = false;
                    continue;
                }
                
                // Check for start of comments/strings
                if (c == '/' && i + 1 < chars.length) {
                    if (chars[i + 1] == '/') break; // Line comment, ignore rest of line
                    if (chars[i + 1] == '*') {
                        inBlockComment = true;
                        i++;
                        continue;
                    }
                }
                if (c == '"') { inString = true; continue; }
                if (c == '\'') { inChar = true; continue; }

                // Brace counting
                if (c == '{') newDepth++;
                else if (c == '}') newDepth--;
            }

            currentBlock.append(lineWithNewline);

            // Logic to decide if we split block
            // If we just closed a top-level structure (depth > 0 -> 0), split.
            if (newDepth == 0 && depth > 0) {
                blocks.add(currentBlock.toString());
                currentBlock.setLength(0);
            }
            // If we are at depth 0 and staying at depth 0, we generally accumulate 
            // (imports, package decls). 
            // However, if the block is getting huge (e.g. massive javadoc), we might want to split?
            // For now, let's just accumulate depth-0 lines until a class starts.
            // But wait, if we have imports, then a class starts, the class start line increases depth.
            // So imports + class start line would be one block? That's fine.
            
            depth = newDepth;
            if (depth < 0) depth = 0; 
        }

        if (currentBlock.length() > 0) {
            blocks.add(currentBlock.toString());
        }

        return blocks;
    }

    private List<CodeChunk> splitHugeBlock(SourceFile sourceFile, String blockContent, int startIndex) {
        List<CodeChunk> chunks = new ArrayList<>();
        String[] lines = blockContent.split("\\R");
        StringBuilder currentChunk = new StringBuilder();
        int currentTokens = 0;
        int idx = startIndex;

        for (String line : lines) {
            String lineWithNewline = line + "\n";
            int lineTokens = estimateTokens(lineWithNewline);

            if (lineTokens > maxTokens) {
                if (currentChunk.length() > 0) {
                    chunks.add(new CodeChunk(sourceFile.relativePath(), idx++, currentChunk.toString()));
                    currentChunk.setLength(0);
                    currentTokens = 0;
                }
                // Massive line split
                int charsPerChunk = maxTokens * 4;
                for (int i = 0; i < lineWithNewline.length(); i += charsPerChunk) {
                    int end = Math.min(lineWithNewline.length(), i + charsPerChunk);
                    chunks.add(new CodeChunk(sourceFile.relativePath(), idx++, lineWithNewline.substring(i, end)));
                }
                continue;
            }

            if (currentTokens + lineTokens > maxTokens) {
                chunks.add(new CodeChunk(sourceFile.relativePath(), idx++, currentChunk.toString()));
                currentChunk.setLength(0);
                currentTokens = 0;
            }
            currentChunk.append(lineWithNewline);
            currentTokens += lineTokens;
        }

        if (currentChunk.length() > 0) {
            chunks.add(new CodeChunk(sourceFile.relativePath(), idx++, currentChunk.toString()));
        }
        return chunks;
    }

    private int estimateTokens(String text) {
        if (text == null || text.isEmpty()) return 0;
        return text.length() / 4;
    }
}
