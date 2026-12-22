package com.example.codereview.dto.review;

import jakarta.validation.constraints.Size;

public class AnalyzePullRequestRequest {
    @Size(max = 500, message = "Custom focus cannot exceed 500 characters")
    private String customFocus; // e.g. "Security focus", "Performance focus", or general

    public AnalyzePullRequestRequest() {
    }

    public AnalyzePullRequestRequest(String customFocus) {
        this.customFocus = customFocus;
    }

    public String getCustomFocus() {
        return customFocus;
    }

    public void setCustomFocus(String customFocus) {
        this.customFocus = customFocus;
    }
}
