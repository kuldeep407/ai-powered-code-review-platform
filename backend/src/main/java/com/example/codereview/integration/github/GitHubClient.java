package com.example.codereview.integration.github;

import com.example.codereview.exception.GitHubIntegrationException;
import com.example.codereview.security.SensitiveDataMasker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Component
public class GitHubClient {

    private static final Logger log = LoggerFactory.getLogger(GitHubClient.class);
    private static final int MAX_PAGES = 3;
    private static final ParameterizedTypeReference<List<Map<String, Object>>> LIST_OF_MAPS =
            new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<Map<String, Object>> MAP_TYPE =
            new ParameterizedTypeReference<>() {};

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final PullRequestDiffParser diffParser;

    @Autowired
    public GitHubClient(ObjectMapper objectMapper,
                        PullRequestDiffParser diffParser,
                        @Value("${app.github.base-url:https://api.github.com}") String baseUrl,
                        @Value("${app.github.connect-timeout-ms:10000}") int connectTimeoutMs,
                        @Value("${app.github.read-timeout-ms:20000}") int readTimeoutMs) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(connectTimeoutMs);
        requestFactory.setReadTimeout(readTimeoutMs);

        this.objectMapper = objectMapper;
        this.diffParser = diffParser;
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .defaultHeader(HttpHeaders.ACCEPT, "application/vnd.github.v3+json")
                .defaultHeader(HttpHeaders.USER_AGENT, "CodeReview-AI-Platform/1.0")
                .defaultHeader("X-GitHub-Api-Version", "2022-11-28")
                .build();
    }

    /**
     * Package-private constructor for unit testing with MockRestServiceServer.
     */
    GitHubClient(RestClient restClient, ObjectMapper objectMapper, PullRequestDiffParser diffParser) {
        this.restClient = restClient;
        this.objectMapper = objectMapper;
        this.diffParser = diffParser;
    }

    public Map<String, Object> getUserProfile(String token) {
        requireToken(token, "connect GitHub account");
        try {
            Map<String, Object> profile = restClient.get()
                    .uri("/user")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token.trim())
                    .retrieve()
                    .body(MAP_TYPE);

            if (profile == null || profile.get("login") == null) {
                throw new GitHubIntegrationException(
                        HttpStatus.BAD_GATEWAY,
                        "GITHUB_INVALID_RESPONSE",
                        "GitHub returned an incomplete user profile response."
                );
            }
            return profile;
        } catch (GitHubIntegrationException e) {
            throw e;
        } catch (HttpStatusCodeException e) {
            throw mapHttpException("authenticate GitHub token", e);
        } catch (ResourceAccessException e) {
            throw mapNetworkException("authenticate GitHub token", e);
        } catch (Exception e) {
            log.error("Unexpected error calling GitHub /user: {}", SensitiveDataMasker.redact(e.getMessage()));
            throw new GitHubIntegrationException(
                    HttpStatus.BAD_GATEWAY,
                    "GITHUB_ERROR",
                    "Failed to authenticate with GitHub API. Please try again."
            );
        }
    }

    public List<Map<String, Object>> getUserRepositories(String token) {
        requireToken(token, "sync repositories");
        List<Map<String, Object>> allRepos = new ArrayList<>();

        try {
            for (int page = 1; page <= MAX_PAGES; page++) {
                String uri = String.format("/user/repos?sort=updated&per_page=100&affiliation=owner,collaborator,organization_member&page=%d", page);
                List<Map<String, Object>> pageRepos = restClient.get()
                        .uri(uri)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token.trim())
                        .retrieve()
                        .body(LIST_OF_MAPS);

                if (pageRepos == null || pageRepos.isEmpty()) {
                    break;
                }
                allRepos.addAll(pageRepos);
                if (pageRepos.size() < 100) {
                    break;
                }
            }
            return allRepos;
        } catch (HttpStatusCodeException e) {
            throw mapHttpException("fetch GitHub repositories", e);
        } catch (ResourceAccessException e) {
            throw mapNetworkException("fetch GitHub repositories", e);
        } catch (GitHubIntegrationException e) {
            throw e;
        } catch (Exception e) {
            log.error("Unexpected error fetching GitHub repositories: {}", SensitiveDataMasker.redact(e.getMessage()));
            throw new GitHubIntegrationException(
                    HttpStatus.BAD_GATEWAY,
                    "GITHUB_ERROR",
                    "Failed to fetch repositories from GitHub API."
            );
        }
    }

    public List<Map<String, Object>> getPullRequests(String owner, String repo, String token) {
        try {
            String uri = String.format("/repos/%s/%s/pulls?state=all&sort=updated&direction=desc&per_page=50", owner, repo);
            RestClient.RequestHeadersSpec<?> req = restClient.get().uri(uri);
            if (token != null && !token.isBlank()) {
                req = req.header(HttpHeaders.AUTHORIZATION, "Bearer " + token.trim());
            }
            List<Map<String, Object>> prs = req.retrieve().body(LIST_OF_MAPS);
            return prs != null ? prs : List.of();
        } catch (HttpStatusCodeException e) {
            throw mapHttpException(String.format("fetch pull requests for %s/%s", owner, repo), e);
        } catch (ResourceAccessException e) {
            throw mapNetworkException(String.format("fetch pull requests for %s/%s", owner, repo), e);
        } catch (GitHubIntegrationException e) {
            throw e;
        } catch (Exception e) {
            log.error("Unexpected error fetching GitHub PRs for {}/{}: {}", owner, repo, SensitiveDataMasker.redact(e.getMessage()));
            throw new GitHubIntegrationException(
                    HttpStatus.BAD_GATEWAY,
                    "GITHUB_ERROR",
                    String.format("Failed to fetch pull requests for %s/%s from GitHub.", owner, repo)
            );
        }
    }

    public Map<String, Object> getPullRequestDetails(String owner, String repo, int prNumber, String token) {
        try {
            String uri = String.format("/repos/%s/%s/pulls/%d", owner, repo, prNumber);
            RestClient.RequestHeadersSpec<?> req = restClient.get().uri(uri);
            if (token != null && !token.isBlank()) {
                req = req.header(HttpHeaders.AUTHORIZATION, "Bearer " + token.trim());
            }
            Map<String, Object> pr = req.retrieve().body(MAP_TYPE);
            if (pr == null) {
                throw new GitHubIntegrationException(
                        HttpStatus.BAD_GATEWAY,
                        "GITHUB_INVALID_RESPONSE",
                        String.format("GitHub returned empty metadata for PR #%d in %s/%s.", prNumber, owner, repo)
                );
            }
            return pr;
        } catch (GitHubIntegrationException e) {
            throw e;
        } catch (HttpStatusCodeException e) {
            throw mapHttpException(String.format("fetch details for PR #%d in %s/%s", prNumber, owner, repo), e);
        } catch (ResourceAccessException e) {
            throw mapNetworkException(String.format("fetch details for PR #%d in %s/%s", prNumber, owner, repo), e);
        } catch (Exception e) {
            log.error("Unexpected error fetching PR #{} details for {}/{}: {}", prNumber, owner, repo, SensitiveDataMasker.redact(e.getMessage()));
            throw new GitHubIntegrationException(
                    HttpStatus.BAD_GATEWAY,
                    "GITHUB_ERROR",
                    String.format("Failed to fetch PR #%d details from GitHub.", prNumber)
            );
        }
    }

    public ParsedPullRequestDiff getPullRequestDiff(String owner, String repo, int prNumber, String token, int maxDiffChars) {
        List<Map<String, Object>> allFiles = new ArrayList<>();
        try {
            for (int page = 1; page <= MAX_PAGES; page++) {
                String uri = String.format("/repos/%s/%s/pulls/%d/files?per_page=100&page=%d", owner, repo, prNumber, page);
                RestClient.RequestHeadersSpec<?> req = restClient.get().uri(uri);
                if (token != null && !token.isBlank()) {
                    req = req.header(HttpHeaders.AUTHORIZATION, "Bearer " + token.trim());
                }
                List<Map<String, Object>> files = req.retrieve().body(LIST_OF_MAPS);
                if (files == null || files.isEmpty()) {
                    break;
                }
                allFiles.addAll(files);
                if (files.size() < 100) {
                    break;
                }
            }
        } catch (HttpStatusCodeException e) {
            throw mapHttpException(String.format("fetch changed files for PR #%d in %s/%s", prNumber, owner, repo), e);
        } catch (ResourceAccessException e) {
            throw mapNetworkException(String.format("fetch changed files for PR #%d in %s/%s", prNumber, owner, repo), e);
        } catch (GitHubIntegrationException e) {
            throw e;
        } catch (Exception e) {
            log.error("Unexpected error fetching files for PR #{} in {}/{}: {}", prNumber, owner, repo, SensitiveDataMasker.redact(e.getMessage()));
            throw new GitHubIntegrationException(
                    HttpStatus.BAD_GATEWAY,
                    "GITHUB_ERROR",
                    String.format("Failed to retrieve PR #%d diff from GitHub.", prNumber)
            );
        }

        if (allFiles.isEmpty()) {
            throw new GitHubIntegrationException(
                    HttpStatus.BAD_REQUEST,
                    "GITHUB_EMPTY_DIFF",
                    String.format("PR #%d in %s/%s has no changed files to analyze.", prNumber, owner, repo)
            );
        }

        ParsedPullRequestDiff parsed = diffParser.parse(allFiles, maxDiffChars);
        if (!parsed.hasTextualChanges()) {
            throw new GitHubIntegrationException(
                    HttpStatus.BAD_REQUEST,
                    "GITHUB_NO_TEXT_DIFF",
                    String.format("PR #%d in %s/%s has no analyzable text diff patches (only binary, empty, or oversized patches).", prNumber, owner, repo)
            );
        }

        return parsed;
    }

    private void requireToken(String token, String action) {
        if (token == null || token.isBlank()) {
            throw new GitHubIntegrationException(
                    HttpStatus.BAD_REQUEST,
                    "GITHUB_TOKEN_REQUIRED",
                    "A valid GitHub Personal Access Token is required to " + action + "."
            );
        }
    }

    private GitHubIntegrationException mapHttpException(String action, HttpStatusCodeException ex) {
        int code = ex.getStatusCode().value();
        String ghMessage = extractGithubErrorMessage(ex.getResponseBodyAsString());
        log.warn("GitHub API error while trying to {}: status={}, detail={}", action, code, SensitiveDataMasker.redact(ghMessage));

        if (code == 401) {
            return new GitHubIntegrationException(
                    HttpStatus.UNAUTHORIZED,
                    "GITHUB_UNAUTHORIZED",
                    "GitHub authentication failed (401): Invalid or expired Personal Access Token. Please reconnect your GitHub account."
            );
        }
        if (code == 403 || code == 429) {
            String remaining = ex.getResponseHeaders() != null ? ex.getResponseHeaders().getFirst("X-RateLimit-Remaining") : null;
            if ("0".equals(remaining) || code == 429 || (ghMessage != null && ghMessage.toLowerCase().contains("rate limit"))) {
                return new GitHubIntegrationException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "GITHUB_RATE_LIMIT",
                        "GitHub API rate limit exceeded. Please wait for the rate limit reset or connect a GitHub token."
                );
            }
            return new GitHubIntegrationException(
                    HttpStatus.FORBIDDEN,
                    "GITHUB_FORBIDDEN",
                    "GitHub access forbidden (403): Ensure your Personal Access Token has the required 'repo' scope."
            );
        }
        if (code == 404) {
            return new GitHubIntegrationException(
                    HttpStatus.NOT_FOUND,
                    "GITHUB_NOT_FOUND",
                    String.format("GitHub resource not found while trying to %s. Verify the repository/PR exists and your token has access.", action)
            );
        }
        if (code >= 400 && code < 500) {
            String detail = ghMessage != null ? ghMessage : "Bad request";
            return new GitHubIntegrationException(
                    HttpStatus.BAD_REQUEST,
                    "GITHUB_BAD_REQUEST",
                    String.format("GitHub API rejected request to %s: %s", action, SensitiveDataMasker.redact(detail))
            );
        }
        return new GitHubIntegrationException(
                HttpStatus.BAD_GATEWAY,
                "GITHUB_UPSTREAM_ERROR",
                String.format("GitHub API is currently unavailable (HTTP %d) while trying to %s.", code, action)
        );
    }

    private GitHubIntegrationException mapNetworkException(String action, ResourceAccessException ex) {
        log.warn("Network/timeout error talking to GitHub while trying to {}: {}", action, SensitiveDataMasker.redact(ex.getMessage()));
        return new GitHubIntegrationException(
                HttpStatus.GATEWAY_TIMEOUT,
                "GITHUB_TIMEOUT",
                String.format("Timed out or failed to reach GitHub API while trying to %s. Please try again.", action),
                ex
        );
    }

    private String extractGithubErrorMessage(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(body);
            if (node.hasNonNull("message")) {
                return node.get("message").asText();
            }
        } catch (Exception ignored) {
            // Fall through to raw body summary
        }
        return body.length() > 200 ? body.substring(0, 200) : body;
    }
}
