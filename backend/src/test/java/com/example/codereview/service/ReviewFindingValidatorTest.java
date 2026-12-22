package com.example.codereview.service;

import com.example.codereview.dto.review.AiReviewPayload;
import com.example.codereview.enums.FindingSeverity;
import com.example.codereview.enums.FindingType;
import com.example.codereview.integration.github.ParsedPullRequestDiff;
import com.example.codereview.integration.github.PullRequestDiffParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ReviewFindingValidatorTest {

    private final PullRequestDiffParser parser = new PullRequestDiffParser();
    private final ReviewFindingValidator validator = new ReviewFindingValidator();

    @Test
    void filtersHallucinatedFilesAndInvalidLineNumbers() {
        String patch = """
                @@ -20,3 +20,4 @@
                 String a = "ok";
                +String sql = "SELECT * FROM users WHERE id=" + id;
                 return sql;
                """;
        ParsedPullRequestDiff diff = parser.parse(
                List.of(Map.of("filename", "src/main/java/UserRepo.java", "status", "modified", "patch", patch)),
                20000
        );

        AiReviewPayload.AiFindingItem validSuffix = finding("UserRepo.java", 21, "SQL Injection risk");
        AiReviewPayload.AiFindingItem validFileNullLine = finding("src/main/java/UserRepo.java", null, "Missing test coverage");
        AiReviewPayload.AiFindingItem invalidLine = finding("src/main/java/UserRepo.java", 999, "Hallucinated line");
        AiReviewPayload.AiFindingItem hallucinatedFile = finding("src/main/java/NonExistent.java", 10, "Hallucinated file");
        AiReviewPayload.AiFindingItem duplicate = finding("src/main/java/UserRepo.java", 21, "SQL Injection risk");

        ReviewFindingValidator.ValidationResult result = validator.validate(
                List.of(validSuffix, validFileNullLine, invalidLine, hallucinatedFile, duplicate),
                diff
        );

        assertEquals(2, result.verifiedFindings().size());
        assertEquals("src/main/java/UserRepo.java", result.verifiedFindings().get(0).getFilePath());
        assertEquals(21, result.verifiedFindings().get(0).getLineNumber());
        assertNull(result.verifiedFindings().get(1).getLineNumber());

        assertEquals(1, result.warnings().size());
        assertTrue(result.warnings().get(0).contains("Filtered 2 unverified AI finding(s)"));
    }

    private AiReviewPayload.AiFindingItem finding(String filePath, Integer line, String title) {
        AiReviewPayload.AiFindingItem item = new AiReviewPayload.AiFindingItem();
        item.setType(FindingType.SECURITY);
        item.setSeverity(FindingSeverity.HIGH);
        item.setTitle(title);
        item.setDescription("Description for " + title);
        item.setSuggestion("Fix " + title);
        item.setFilePath(filePath);
        item.setLineNumber(line);
        return item;
    }
}
