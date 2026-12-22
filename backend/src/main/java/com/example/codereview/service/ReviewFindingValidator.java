package com.example.codereview.service;

import com.example.codereview.dto.review.AiReviewPayload;
import com.example.codereview.integration.github.ParsedPullRequestDiff;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Validates LLM-generated findings against the actual Pull Request diff
 * to eliminate hallucinated file paths and invalid line numbers.
 */
@Component
public class ReviewFindingValidator {

    private static final Logger log = LoggerFactory.getLogger(ReviewFindingValidator.class);

    public ValidationResult validate(List<AiReviewPayload.AiFindingItem> rawFindings, ParsedPullRequestDiff parsedDiff) {
        List<String> warnings = new ArrayList<>();
        if (parsedDiff.isTruncated() && parsedDiff.getTruncationNotice() != null) {
            warnings.add(parsedDiff.getTruncationNotice());
        }

        if (rawFindings == null || rawFindings.isEmpty()) {
            return new ValidationResult(List.of(), warnings);
        }

        List<AiReviewPayload.AiFindingItem> verified = new ArrayList<>();
        Set<String> dedupeKeys = new HashSet<>();
        int invalidFileCount = 0;
        int invalidLineCount = 0;

        for (AiReviewPayload.AiFindingItem item : rawFindings) {
            if (item == null || item.getTitle() == null || item.getTitle().isBlank()) {
                continue;
            }

            Optional<ParsedPullRequestDiff.ChangedFileDiff> matchedFile = parsedDiff.resolveFile(item.getFilePath());
            if (matchedFile.isEmpty()) {
                invalidFileCount++;
                log.debug("Discarded AI finding '{}' due to unknown filePath '{}'", item.getTitle(), item.getFilePath());
                continue;
            }

            ParsedPullRequestDiff.ChangedFileDiff fileDiff = matchedFile.get();
            Integer lineNumber = item.getLineNumber();
            if (lineNumber != null && !fileDiff.isValidLineNumber(lineNumber)) {
                invalidLineCount++;
                log.debug("Discarded AI finding '{}' on '{}' due to invalid lineNumber {} (not in PR diff hunks)",
                        item.getTitle(), fileDiff.getFilePath(), lineNumber);
                continue;
            }

            String canonicalPath = fileDiff.getFilePath();
            String dedupeKey = (canonicalPath + "|" + lineNumber + "|" + item.getTitle().trim().toLowerCase(Locale.ROOT));
            if (!dedupeKeys.add(dedupeKey)) {
                continue;
            }

            AiReviewPayload.AiFindingItem sanitized = new AiReviewPayload.AiFindingItem();
            sanitized.setType(item.getType());
            sanitized.setSeverity(item.getSeverity());
            sanitized.setTitle(truncate(item.getTitle().trim(), 255));
            sanitized.setDescription(item.getDescription().trim());
            sanitized.setSuggestion(item.getSuggestion() != null ? item.getSuggestion().trim() : null);
            sanitized.setFilePath(canonicalPath);
            sanitized.setLineNumber(lineNumber);
            verified.add(sanitized);
        }

        int totalFiltered = invalidFileCount + invalidLineCount;
        if (totalFiltered > 0) {
            String msg = String.format(
                    "Filtered %d unverified AI finding(s) that referenced non-changed files (%d) or line numbers outside the PR diff (%d).",
                    totalFiltered, invalidFileCount, invalidLineCount
            );
            warnings.add(msg);
            log.info("Review validation complete: verified={}, filtered={} (invalidFile={}, invalidLine={})",
                    verified.size(), totalFiltered, invalidFileCount, invalidLineCount);
        }

        return new ValidationResult(verified, warnings);
    }

    private String truncate(String value, int maxLen) {
        if (value == null || value.length() <= maxLen) {
            return value;
        }
        return value.substring(0, maxLen - 3) + "...";
    }

    public record ValidationResult(
            List<AiReviewPayload.AiFindingItem> verifiedFindings,
            List<String> warnings
    ) {
    }
}
