package com.example.codereview.dto.repository;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public class ConnectGithubRequest {

    @NotBlank(message = "GitHub Personal Access Token is required")
    @Size(min = 10, max = 500, message = "GitHub token length is invalid")
    private String token;

    @Size(max = 100, message = "GitHub username cannot exceed 100 characters")
    private String username;

    public ConnectGithubRequest() {
    }

    public ConnectGithubRequest(String token, String username) {
        this.token = token;
        this.username = username;
    }

    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = token;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }
}
