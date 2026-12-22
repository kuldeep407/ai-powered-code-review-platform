package com.example.codereview.integration.github;

import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses GitHub Pull Request file patches into exact changed-line sets and
 * produces line-numbered diff text so LLM findings remain grounded in actual code lines.
 */
@Component
public class PullRequestDiffParser {

    private static final Pattern HUNK_HEADER_PATTERN =
            Pattern.compile("^@@ -(\\d+)(?:,\\d+)? \\+(\\d+)(?:,\\d+)? @@(.*)$");

    public ParsedPullRequestDiff parse(List<Map<String, Object>> githubFiles, int maxDiffChars) {
        if (githubFiles == null || githubFiles.isEmpty()) {
            return new ParsedPullRequestDiff(List.of(), "", "", false, null);
        }

        List<ParsedPullRequestDiff.ChangedFileDiff> parsedFiles = new ArrayList<>();
        StringBuilder promptDiff = new StringBuilder();
        StringBuilder fingerprintSource = new StringBuilder();
        boolean truncated = false;
        int omittedFiles = 0;

        for (Map<String, Object> file : githubFiles) {
            String rawFilename = file.get("filename") != null ? String.valueOf(file.get("filename")) : "";
            String filename = ParsedPullRequestDiff.normalizePath(rawFilename);
            if (filename.isBlank()) {
                continue;
            }
            String status = file.get("status") != null ? String.valueOf(file.get("status")) : "modified";
            String patch = file.get("patch") != null ? String.valueOf(file.get("patch")) : null;

            Set<Integer> addedLines = new LinkedHashSet<>();
            Set<Integer> hunkNewLines = new LinkedHashSet<>();
            Set<Integer> removedLines = new LinkedHashSet<>();

            StringBuilder fileSection = new StringBuilder();
            fileSection.append("=== File: ").append(filename)
                    .append(" (status: ").append(status).append(") ===\n");

            if (patch != null && !patch.isBlank()) {
                fingerprintSource.append(filename).append('|').append(status).append('|').append(patch).append('\n');
                annotatePatch(patch, addedLines, hunkNewLines, removedLines, fileSection);
            } else {
                fingerprintSource.append(filename).append('|').append(status).append("|no-patch\n");
                fileSection.append("(No text diff patch returned by GitHub - binary, renamed without changes, or oversized file)\n");
            }
            fileSection.append("\n");

            boolean hasPatch = patch != null && !patch.isBlank();
            parsedFiles.add(new ParsedPullRequestDiff.ChangedFileDiff(
                    filename, status, addedLines, hunkNewLines, removedLines, hasPatch
            ));

            if (!truncated) {
                if (promptDiff.length() + fileSection.length() <= maxDiffChars) {
                    promptDiff.append(fileSection);
                } else if (promptDiff.isEmpty() && maxDiffChars > 200) {
                    // Include a cleanly bounded slice of the first large file
                    promptDiff.append(fileSection, 0, Math.min(fileSection.length(), maxDiffChars));
                    promptDiff.append("\n... [diff truncated due to size limit]\n");
                    truncated = true;
                } else {
                    truncated = true;
                    omittedFiles++;
                }
            } else {
                omittedFiles++;
            }
        }

        String truncationNotice = null;
        if (truncated) {
            truncationNotice = omittedFiles > 0
                    ? String.format("Large PR diff exceeded AI context limit (%d chars); %d file(s) were omitted from analysis.", maxDiffChars, omittedFiles)
                    : String.format("Large PR diff was truncated to %d characters to fit AI context limits.", maxDiffChars);
        }

        return new ParsedPullRequestDiff(
                parsedFiles,
                promptDiff.toString(),
                fingerprintSource.toString(),
                truncated,
                truncationNotice
        );
    }

    private void annotatePatch(String patch,
                               Set<Integer> addedLines,
                               Set<Integer> hunkNewLines,
                               Set<Integer> removedLines,
                               StringBuilder out) {
        String[] lines = patch.split("\\R", -1);
        int oldLine = 0;
        int newLine = 0;
        boolean inHunk = false;

        for (String line : lines) {
            Matcher matcher = HUNK_HEADER_PATTERN.matcher(line);
            if (matcher.matches()) {
                oldLine = Integer.parseInt(matcher.group(1));
                newLine = Integer.parseInt(matcher.group(2));
                inHunk = true;
                out.append(line).append('\n');
                continue;
            }

            if (!inHunk) {
                out.append(line).append('\n');
                continue;
            }

            if (line.startsWith("\\ No newline at end of file")) {
                out.append(line).append('\n');
            } else if (line.startsWith("+")) {
                addedLines.add(newLine);
                hunkNewLines.add(newLine);
                out.append(String.format("[L%d] + %s%n", newLine, line.substring(1)));
                newLine++;
            } else if (line.startsWith("-")) {
                removedLines.add(oldLine);
                out.append(String.format("[OLD L%d] - %s%n", oldLine, line.substring(1)));
                oldLine++;
            } else if (line.startsWith(" ")) {
                hunkNewLines.add(newLine);
                out.append(String.format("[L%d]   %s%n", newLine, line.substring(1)));
                oldLine++;
                newLine++;
            } else if (!line.isEmpty()) {
                // Unexpected patch line without prefix
                out.append(line).append('\n');
            }
        }
    }
}
