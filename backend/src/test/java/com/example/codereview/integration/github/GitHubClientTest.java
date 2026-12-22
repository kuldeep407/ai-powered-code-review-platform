package com.example.codereview.integration.github;

import com.example.codereview.exception.GitHubIntegrationException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class GitHubClientTest {

    private MockRestServiceServer mockServer;
    private GitHubClient gitHubClient;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.github.com");
        mockServer = MockRestServiceServer.bindTo(builder).build();
        gitHubClient = new GitHubClient(builder.build(), new ObjectMapper(), new PullRequestDiffParser());
    }

    @Test
    void getUserProfileThrowsUnauthorizedOnInvalidTokenInsteadOfFakeUser() {
        mockServer.expect(requestTo("https://api.github.com/user"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer bad_token"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"message\":\"Bad credentials\"}"));

        GitHubIntegrationException ex = assertThrows(GitHubIntegrationException.class,
                () -> gitHubClient.getUserProfile("bad_token"));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatus());
        assertEquals("GITHUB_UNAUTHORIZED", ex.getErrorCode());
    }

    @Test
    void getUserRepositoriesReturnsEmptyListWhenAccountHasNoRepos() {
        mockServer.expect(requestTo("https://api.github.com/user/repos?sort=updated&per_page=100&affiliation=owner,collaborator,organization_member&page=1"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        List<Map<String, Object>> repos = gitHubClient.getUserRepositories("ghp_valid_token_123456");
        assertTrue(repos.isEmpty(), "Empty GitHub account must return empty list, never demo repos");
    }

    @Test
    void getPullRequestsThrowsRateLimitOn403WithZeroRemaining() {
        HttpHeaders headers = new HttpHeaders();
        headers.add("X-RateLimit-Remaining", "0");

        mockServer.expect(requestTo("https://api.github.com/repos/octocat/hello/pulls?state=all&sort=updated&direction=desc&per_page=50"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN)
                        .headers(headers)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"message\":\"API rate limit exceeded\"}"));

        GitHubIntegrationException ex = assertThrows(GitHubIntegrationException.class,
                () -> gitHubClient.getPullRequests("octocat", "hello", "ghp_valid_token_123456"));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.getStatus());
        assertEquals("GITHUB_RATE_LIMIT", ex.getErrorCode());
    }

    @Test
    void getPullRequestDiffThrowsWhenNoChangedFilesReturned() {
        mockServer.expect(requestTo("https://api.github.com/repos/octocat/hello/pulls/7/files?per_page=100&page=1"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        GitHubIntegrationException ex = assertThrows(GitHubIntegrationException.class,
                () -> gitHubClient.getPullRequestDiff("octocat", "hello", 7, "ghp_valid_token_123456", 28000));
        assertEquals("GITHUB_EMPTY_DIFF", ex.getErrorCode());
    }

    @Test
    void getPullRequestDiffParsesRealGithubFiles() {
        String filesJson = """
                [
                  {
                    "filename": "src/App.java",
                    "status": "modified",
                    "patch": "@@ -1,2 +1,3 @@\\n class App {\\n+  int x = 1;\\n }"
                  }
                ]
                """;
        mockServer.expect(requestTo("https://api.github.com/repos/octocat/hello/pulls/7/files?per_page=100&page=1"))
                .andRespond(withSuccess(filesJson, MediaType.APPLICATION_JSON));

        ParsedPullRequestDiff diff = gitHubClient.getPullRequestDiff("octocat", "hello", 7, "ghp_valid_token_123456", 28000);
        assertEquals(List.of("src/App.java"), diff.getChangedFilePaths());
        assertTrue(diff.getFiles().get(0).isValidLineNumber(2));
    }
}
