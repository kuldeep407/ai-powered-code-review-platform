package com.example.codereview.security;

import java.util.regex.Pattern;

/**
 * Redacts sensitive tokens and authorization headers before logging or returning error messages.
 */
public final class SensitiveDataMasker {

    private static final Pattern TOKEN_PATTERN = Pattern.compile(
            "(gh[pousr]_[A-Za-z0-9_]{10,}|github_pat_[A-Za-z0-9_]{10,}|gsk_[A-Za-z0-9]{10,}|Bearer\\s+[A-Za-z0-9._\\-]{10,})",
            Pattern.CASE_INSENSITIVE
    );

    private SensitiveDataMasker() {
    }

    public static String redact(String input) {
        if (input == null || input.isBlank()) {
            return input;
        }
        return TOKEN_PATTERN.matcher(input).replaceAll("[REDACTED]");
    }
}
