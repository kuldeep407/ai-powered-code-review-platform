package com.example.codereview.service;

import com.example.codereview.dto.review.AiReviewPayload;
import com.example.codereview.dto.review.AnalyzePullRequestRequest;
import com.example.codereview.dto.review.ReviewResponse;
import com.example.codereview.entity.*;
import com.example.codereview.enums.FindingSeverity;
import com.example.codereview.enums.FindingType;
import com.example.codereview.enums.PullRequestStatus;
import com.example.codereview.exception.AiServiceException;
import com.example.codereview.integration.github.GitHubClient;
import com.example.codereview.integration.github.ParsedPullRequestDiff;
import com.example.codereview.integration.github.PullRequestDiffParser;
import com.example.codereview.integration.groq.GroqClient;
import com.example.codereview.integration.groq.GroqPromptBuilder;
import com.example.codereview.mapper.ReviewMapper;
import com.example.codereview.repository.CodeReviewRepository;
import com.example.codereview.repository.GithubAccountRepository;
import com.example.codereview.repository.PullRequestRepository;
import com.example.codereview.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CodeReviewServiceTest {

    @Mock private CodeReviewRepository codeReviewRepository;
    @Mock private PullRequestRepository pullRequestRepository;
    @Mock private UserRepository userRepository;
    @Mock private GithubAccountRepository githubAccountRepository;
    @Mock private GitHubClient gitHubClient;
    @Mock private GroqClient groqClient;
    @Mock private ActivityService activityService;
    @Mock private TransactionTemplate transactionTemplate;

    private CodeReviewService codeReviewService;
    private PullRequestDiffParser diffParser;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper();
        diffParser = new PullRequestDiffParser();
        codeReviewService = new CodeReviewService(
                codeReviewRepository,
                pullRequestRepository,
                userRepository,
                githubAccountRepository,
                gitHubClient,
                groqClient,
                new GroqPromptBuilder(),
                new ReviewFindingValidator(),
                new ReviewMapper(objectMapper),
                activityService,
                objectMapper,
                transactionTemplate,
                28000
        );

        lenient().when(transactionTemplate.execute(any())).thenAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            return callback.doInTransaction(null);
        });
    }

    @Test
    void repeatAnalysisIncrementsRunNumberAndFiltersHallucinations() {
        User owner = new User(1L, "Dev", "dev@example.com", "hash", null);
        RepositoryEntity repo = buildRepo(10L, owner);
        PullRequest pr = buildPr(100L, repo, 42);
        GithubAccount gh = new GithubAccount();
        gh.setAccessToken("ghp_real_token");

        when(pullRequestRepository.findById(100L)).thenReturn(Optional.of(pr));
        when(userRepository.findById(1L)).thenReturn(Optional.of(owner));
        when(githubAccountRepository.findByUserId(1L)).thenReturn(Optional.of(gh));
        when(gitHubClient.getPullRequestDetails("octo", "app", 42, "ghp_real_token"))
                .thenReturn(Map.of("state", "open", "head", Map.of("sha", "abc123456789")));

        ParsedPullRequestDiff parsedDiff = diffParser.parse(
                List.of(Map.of("filename", "src/Service.java", "status", "modified",
                        "patch", "@@ -5,2 +5,3 @@\n void run() {\n+  doWork();\n }")),
                28000
        );
        when(gitHubClient.getPullRequestDiff("octo", "app", 42, "ghp_real_token", 28000))
                .thenReturn(parsedDiff);

        AiReviewPayload payload = new AiReviewPayload();
        payload.setSummary("Good change");
        payload.setScore(9);
        payload.setStrengths(List.of("Concise"));
        payload.setImprovements(List.of("Add unit test"));

        AiReviewPayload.AiFindingItem valid = new AiReviewPayload.AiFindingItem();
        valid.setType(FindingType.BUG);
        valid.setSeverity(FindingSeverity.MEDIUM);
        valid.setTitle("Missing null check");
        valid.setDescription("doWork may fail");
        valid.setFilePath("src/Service.java");
        valid.setLineNumber(6);

        AiReviewPayload.AiFindingItem hallucinated = new AiReviewPayload.AiFindingItem();
        hallucinated.setType(FindingType.SECURITY);
        hallucinated.setSeverity(FindingSeverity.HIGH);
        hallucinated.setTitle("Fake issue");
        hallucinated.setDescription("In fake file");
        hallucinated.setFilePath("src/FakeFile.java");
        hallucinated.setLineNumber(10);

        payload.setFindings(List.of(valid, hallucinated));
        when(groqClient.callGroq(anyString(), anyString())).thenReturn(payload);
        when(codeReviewRepository.findMaxRunNumberByPullRequestId(100L)).thenReturn(1);
        when(codeReviewRepository.save(any(CodeReview.class))).thenAnswer(inv -> {
            CodeReview cr = inv.getArgument(0);
            cr.setId(55L);
            return cr;
        });

        ReviewResponse response = codeReviewService.analyzePullRequest(100L, 1L, new AnalyzePullRequestRequest("security"));

        assertEquals(2, response.getRunNumber());
        assertEquals("abc123456789", response.getCommitSha());
        assertEquals("security", response.getCustomFocus());
        assertEquals(1, response.getFindings().size());
        assertEquals("src/Service.java", response.getFindings().get(0).getFilePath());
        assertEquals(1, response.getWarnings().size());

        ArgumentCaptor<CodeReview> savedCaptor = ArgumentCaptor.forClass(CodeReview.class);
        verify(codeReviewRepository).save(savedCaptor.capture());
        assertNotNull(savedCaptor.getValue().getDiffHash());
    }

    @Test
    void doesNotPersistAnythingWhenGroqFails() {
        User owner = new User(1L, "Dev", "dev@example.com", "hash", null);
        RepositoryEntity repo = buildRepo(10L, owner);
        PullRequest pr = buildPr(100L, repo, 42);

        when(pullRequestRepository.findById(100L)).thenReturn(Optional.of(pr));
        when(githubAccountRepository.findByUserId(1L)).thenReturn(Optional.empty());
        when(gitHubClient.getPullRequestDetails("octo", "app", 42, null))
                .thenReturn(Map.of("state", "open"));
        ParsedPullRequestDiff parsedDiff = diffParser.parse(
                List.of(Map.of("filename", "src/Service.java", "status", "modified",
                        "patch", "@@ -1,1 +1,2 @@\n a\n+b")),
                28000
        );
        when(gitHubClient.getPullRequestDiff("octo", "app", 42, null, 28000)).thenReturn(parsedDiff);
        when(groqClient.callGroq(anyString(), anyString()))
                .thenThrow(new AiServiceException(HttpStatus.TOO_MANY_REQUESTS, "GROQ_RATE_LIMIT", "Rate limit", 10));

        assertThrows(AiServiceException.class,
                () -> codeReviewService.analyzePullRequest(100L, 1L, null));

        verify(codeReviewRepository, never()).save(any());
    }

    @Test
    void rejectsNonOwnerAccess() {
        User owner = new User(1L, "Dev", "dev@example.com", "hash", null);
        RepositoryEntity repo = buildRepo(10L, owner);
        PullRequest pr = buildPr(100L, repo, 42);

        when(pullRequestRepository.findById(100L)).thenReturn(Optional.of(pr));

        assertThrows(AccessDeniedException.class,
                () -> codeReviewService.analyzePullRequest(100L, 999L, null));
    }

    private RepositoryEntity buildRepo(Long id, User owner) {
        RepositoryEntity repo = new RepositoryEntity();
        repo.setId(id);
        repo.setUser(owner);
        repo.setOwner("octo");
        repo.setName("app");
        repo.setFullName("octo/app");
        return repo;
    }

    private PullRequest buildPr(Long id, RepositoryEntity repo, int prNumber) {
        PullRequest pr = new PullRequest();
        pr.setId(id);
        pr.setRepository(repo);
        pr.setPrNumber(prNumber);
        pr.setTitle("Test PR");
        pr.setAuthor("octo");
        pr.setSourceBranch("feat");
        pr.setTargetBranch("main");
        pr.setStatus(PullRequestStatus.OPEN);
        return pr;
    }
}
