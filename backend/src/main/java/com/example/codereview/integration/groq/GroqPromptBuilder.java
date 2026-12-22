package com.example.codereview.integration.groq;

import com.example.codereview.entity.PullRequest;
import com.example.codereview.integration.github.ParsedPullRequestDiff;
import org.springframework.stereotype.Component;

@Component
public class GroqPromptBuilder {

    public String buildSystemPrompt() {
        return """
                You are a senior software architect and expert code reviewer.
                Your task is to perform an objective, high-quality, actionable code review of the given Pull Request code changes.
                
                Strict Grounding Rules:
                1. Analyze ONLY the provided code diff and changed files listed below. Do NOT hallucinate files, functions, or line numbers that are not in the diff.
                2. Every line in the diff is annotated with its exact file line number like [L48] or [OLD L40].
                3. Every finding MUST reference an exact file path from the Changed Files list in "filePath".
                4. "lineNumber" MUST be an exact integer line number shown in [L<num>] (or [OLD L<num>] for removed files) in the diff for that file, or null if the finding applies to the file as a whole. NEVER guess or invent line numbers.
                5. Categorize each finding using ONLY one of these 5 types:
                   - BUG: logical errors, null pointer risks, edge case mishandling, concurrency flaws
                   - SECURITY: injection vulnerabilities, unsafe auth/tokens, sensitive data exposure, lack of validation
                   - PERFORMANCE: redundant calculations, N+1 query patterns, memory leaks, unclosed resources
                   - MAINTAINABILITY: excessive coupling, poor naming, duplicated code, missing error handling
                   - CODE_QUALITY: style inconsistencies, anti-patterns, missing documentation
                6. Severity must be strictly one of: CRITICAL, HIGH, MEDIUM, LOW.
                7. Provide a quality "score" integer from 1 (terrible) to 10 (flawless).
                8. Highlight 2-3 genuine "strengths" and 1-3 overall "improvements". If the diff is clean and has no real issues, return an empty "findings" array [].
                9. Return STRICTLY a valid JSON object matching the schema below without markdown wrappers or extra prose.
                
                Expected JSON format:
                {
                  "summary": "Concise executive overview of the PR changes",
                  "score": 8,
                  "strengths": ["Clear separation of concerns", "Thorough input checks"],
                  "findings": [
                    {
                      "type": "BUG",
                      "severity": "HIGH",
                      "title": "Potential NullPointerException on missing user lookup",
                      "description": "If user is not found, orElse(null) will cause downstream NPE",
                      "suggestion": "Use orElseThrow(() -> new ResourceNotFoundException(...))",
                      "filePath": "src/main/java/com/example/UserService.java",
                      "lineNumber": 48
                    }
                  ],
                  "improvements": ["Add integration tests for failure cases"]
                }
                """;
    }

    public String buildUserPrompt(PullRequest pr, ParsedPullRequestDiff parsedDiff, String customFocus) {
        StringBuilder sb = new StringBuilder();
        sb.append("Please analyze the following Pull Request:\n");
        sb.append("PR #").append(pr.getPrNumber()).append(": ").append(pr.getTitle()).append("\n");
        sb.append("Author: ").append(pr.getAuthor()).append("\n");
        sb.append("Branches: ").append(pr.getSourceBranch()).append(" -> ").append(pr.getTargetBranch()).append("\n");
        if (pr.getDescription() != null && !pr.getDescription().isBlank()) {
            sb.append("PR Description: ").append(pr.getDescription()).append("\n");
        }
        if (customFocus != null && !customFocus.isBlank()) {
            sb.append("Custom Focus Request: ").append(customFocus.trim()).append("\n");
        }

        sb.append("\nChanged Files in this Pull Request:\n");
        for (String path : parsedDiff.getChangedFilePaths()) {
            sb.append("- ").append(path).append("\n");
        }

        sb.append("\nLine-Numbered Code Diff:\n");
        sb.append(parsedDiff.getFormattedPromptDiff());
        sb.append("\nRemember to return ONLY the valid JSON object referencing ONLY the changed files and [L<num>] lines above.");
        return sb.toString();
    }
}
