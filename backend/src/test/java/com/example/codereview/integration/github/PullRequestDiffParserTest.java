package com.example.codereview.integration.github;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PullRequestDiffParserTest {

    private final PullRequestDiffParser parser = new PullRequestDiffParser();

    @Test
    void parsesHunksAndAnnotatesExactNewLineNumbers() {
        String patch = """
                @@ -10,4 +10,6 @@ public class AuthService {
                 public void login() {
                -    return oldLogin();
                +    validateInput();
                +    return newLogin();
                 }
                \\ No newline at end of file
                """;

        List<Map<String, Object>> files = List.of(
                Map.of(
                        "filename", "backend/src/main/java/AuthService.java",
                        "status", "modified",
                        "patch", patch
                )
        );

        ParsedPullRequestDiff diff = parser.parse(files, 20000);

        assertTrue(diff.hasTextualChanges());
        assertFalse(diff.isTruncated());
        assertEquals(1, diff.getFiles().size());

        ParsedPullRequestDiff.ChangedFileDiff file = diff.getFiles().get(0);
        assertEquals("backend/src/main/java/AuthService.java", file.getFilePath());
        assertTrue(file.getAddedLines().containsAll(List.of(11, 12)));
        assertEquals(2, file.getAddedLines().size());
        assertTrue(file.getHunkNewLines().containsAll(List.of(10, 11, 12, 13)));
        assertFalse(file.isValidLineNumber(50));
        assertTrue(file.isValidLineNumber(11));

        assertTrue(diff.getFormattedPromptDiff().contains("[L11] +     validateInput();"));
        assertTrue(diff.getFormattedPromptDiff().contains("[L12] +     return newLogin();"));
        assertTrue(diff.getFormattedPromptDiff().contains("[OLD L11] -     return oldLogin();"));
    }

    @Test
    void truncatesExcessiveDiffCleanlyWithNotice() {
        String longPatch = "@@ -1,1 +1,2 @@\n+line one\n+line two with extra content to exceed limit\n";
        List<Map<String, Object>> files = List.of(
                Map.of("filename", "a.java", "status", "modified", "patch", longPatch),
                Map.of("filename", "b.java", "status", "modified", "patch", longPatch)
        );

        ParsedPullRequestDiff diff = parser.parse(files, 160);

        assertTrue(diff.isTruncated());
        assertNotNull(diff.getTruncationNotice());
        assertTrue(diff.getTruncationNotice().contains("omitted"));
    }
}
