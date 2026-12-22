package com.example.codereview.integration.github;

import java.util.*;

/**
 * Structured representation of a Pull Request's changed files and valid diff line numbers
 * extracted from the GitHub Pull Request Files API.
 */
public class ParsedPullRequestDiff {

    private final List<ChangedFileDiff> files;
    private final String formattedPromptDiff;
    private final String rawDiffFingerprintSource;
    private final boolean truncated;
    private final String truncationNotice;

    public ParsedPullRequestDiff(List<ChangedFileDiff> files,
                                 String formattedPromptDiff,
                                 String rawDiffFingerprintSource,
                                 boolean truncated,
                                 String truncationNotice) {
        this.files = Collections.unmodifiableList(files);
        this.formattedPromptDiff = formattedPromptDiff;
        this.rawDiffFingerprintSource = rawDiffFingerprintSource;
        this.truncated = truncated;
        this.truncationNotice = truncationNotice;
    }

    public List<ChangedFileDiff> getFiles() {
        return files;
    }

    public String getFormattedPromptDiff() {
        return formattedPromptDiff;
    }

    public String getRawDiffFingerprintSource() {
        return rawDiffFingerprintSource;
    }

    public boolean isTruncated() {
        return truncated;
    }

    public String getTruncationNotice() {
        return truncationNotice;
    }

    public List<String> getChangedFilePaths() {
        return files.stream().map(ChangedFileDiff::getFilePath).toList();
    }

    public boolean hasTextualChanges() {
        return files.stream().anyMatch(ChangedFileDiff::hasPatchLines);
    }

    /**
     * Resolves an AI-reported file path to an exact changed file in this PR.
     * Supports exact normalized match, case-insensitive exact match, or unique suffix match.
     */
    public Optional<ChangedFileDiff> resolveFile(String reportedPath) {
        if (reportedPath == null || reportedPath.isBlank()) {
            return Optional.empty();
        }
        String normalized = normalizePath(reportedPath);
        if (normalized.isEmpty()) {
            return Optional.empty();
        }

        for (ChangedFileDiff file : files) {
            if (file.getFilePath().equals(normalized)) {
                return Optional.of(file);
            }
        }
        for (ChangedFileDiff file : files) {
            if (file.getFilePath().equalsIgnoreCase(normalized)) {
                return Optional.of(file);
            }
        }

        // Unique suffix match (e.g. "UserService.java" -> "backend/src/.../UserService.java")
        List<ChangedFileDiff> suffixMatches = new ArrayList<>();
        String suffixWithSlash = "/" + normalized;
        for (ChangedFileDiff file : files) {
            String candidate = file.getFilePath();
            if (candidate.endsWith(suffixWithSlash) || candidate.equalsIgnoreCase(normalized)) {
                suffixMatches.add(file);
            }
        }
        if (suffixMatches.size() == 1) {
            return Optional.of(suffixMatches.get(0));
        }

        return Optional.empty();
    }

    public static String normalizePath(String rawPath) {
        String p = rawPath.trim().replace('\\', '/');
        while (p.startsWith("./")) {
            p = p.substring(2);
        }
        if (p.startsWith("a/") || p.startsWith("b/")) {
            p = p.substring(2);
        }
        while (p.startsWith("/")) {
            p = p.substring(1);
        }
        return p;
    }

    public static class ChangedFileDiff {
        private final String filePath;
        private final String status;
        private final Set<Integer> addedLines;
        private final Set<Integer> hunkNewLines;
        private final Set<Integer> removedLines;
        private final boolean hasPatch;

        public ChangedFileDiff(String filePath,
                               String status,
                               Set<Integer> addedLines,
                               Set<Integer> hunkNewLines,
                               Set<Integer> removedLines,
                               boolean hasPatch) {
            this.filePath = filePath;
            this.status = status;
            this.addedLines = Collections.unmodifiableSet(addedLines);
            this.hunkNewLines = Collections.unmodifiableSet(hunkNewLines);
            this.removedLines = Collections.unmodifiableSet(removedLines);
            this.hasPatch = hasPatch;
        }

        public String getFilePath() {
            return filePath;
        }

        public String getStatus() {
            return status;
        }

        public Set<Integer> getAddedLines() {
            return addedLines;
        }

        public Set<Integer> getHunkNewLines() {
            return hunkNewLines;
        }

        public Set<Integer> getRemovedLines() {
            return removedLines;
        }

        public boolean isHasPatch() {
            return hasPatch;
        }

        public boolean hasPatchLines() {
            return hasPatch && (!hunkNewLines.isEmpty() || !removedLines.isEmpty());
        }

        public boolean isValidLineNumber(Integer lineNumber) {
            if (lineNumber == null || lineNumber <= 0 || !hasPatch) {
                return false;
            }
            if ("removed".equalsIgnoreCase(status)) {
                return removedLines.contains(lineNumber);
            }
            return hunkNewLines.contains(lineNumber);
        }
    }
}
