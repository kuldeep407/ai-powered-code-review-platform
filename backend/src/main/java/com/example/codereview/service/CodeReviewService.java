package com.example.codereview.service;

import com.example.codereview.dto.review.AiReviewPayload;
import com.example.codereview.dto.review.AnalyzePullRequestRequest;
import com.example.codereview.dto.review.ReviewResponse;
import com.example.codereview.entity.*;
import com.example.codereview.enums.PullRequestStatus;
import com.example.codereview.enums.ReviewStatus;
import com.example.codereview.exception.ConflictException;
import com.example.codereview.exception.ResourceNotFoundException;
import com.example.codereview.integration.github.GitHubClient;
import com.example.codereview.integration.github.ParsedPullRequestDiff;
import com.example.codereview.integration.groq.GroqClient;
import com.example.codereview.integration.groq.GroqPromptBuilder;
import com.example.codereview.mapper.ReviewMapper;
import com.example.codereview.repository.CodeReviewRepository;
import com.example.codereview.repository.GithubAccountRepository;
import com.example.codereview.repository.PullRequestRepository;
import com.example.codereview.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class CodeReviewService {

    private static final Logger log = LoggerFactory.getLogger(CodeReviewService.class);

    private final CodeReviewRepository codeReviewRepository;
    private final PullRequestRepository pullRequestRepository;
    private final UserRepository userRepository;
    private final GithubAccountRepository githubAccountRepository;
    private final GitHubClient gitHubClient;
    private final GroqClient groqClient;
    private final GroqPromptBuilder promptBuilder;
    private final ReviewFindingValidator findingValidator;
    private final ReviewMapper reviewMapper;
    private final ActivityService activityService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final int maxDiffChars;

    private final ConcurrentHashMap<Long, Boolean> inFlightPrAnalyses = new ConcurrentHashMap<>();

    public CodeReviewService(CodeReviewRepository codeReviewRepository,
                             PullRequestRepository pullRequestRepository,
                             UserRepository userRepository,
                             GithubAccountRepository githubAccountRepository,
                             GitHubClient gitHubClient,
                             GroqClient groqClient,
                             GroqPromptBuilder promptBuilder,
                             ReviewFindingValidator findingValidator,
                             ReviewMapper reviewMapper,
                             ActivityService activityService,
                             ObjectMapper objectMapper,
                             TransactionTemplate transactionTemplate,
                             @Value("${app.groq.max-diff-chars:28000}") int maxDiffChars) {
        this.codeReviewRepository = codeReviewRepository;
        this.pullRequestRepository = pullRequestRepository;
        this.userRepository = userRepository;
        this.githubAccountRepository = githubAccountRepository;
        this.gitHubClient = gitHubClient;
        this.groqClient = groqClient;
        this.promptBuilder = promptBuilder;
        this.findingValidator = findingValidator;
        this.reviewMapper = reviewMapper;
        this.activityService = activityService;
        this.objectMapper = objectMapper;
        this.transactionTemplate = transactionTemplate;
        this.maxDiffChars = maxDiffChars;
    }

    public ReviewResponse analyzePullRequest(Long prId, Long userId, AnalyzePullRequestRequest request) {
        if (inFlightPrAnalyses.putIfAbsent(prId, Boolean.TRUE) != null) {
            throw new ConflictException("An AI code review analysis is already in progress for this pull request. Please wait for it to finish.");
        }

        try {
            AnalysisContext ctx = loadAnalysisContext(prId, userId);
            String customFocus = request != null && request.getCustomFocus() != null
                    ? request.getCustomFocus().trim()
                    : null;
            if (customFocus != null && customFocus.isEmpty()) {
                customFocus = null;
            }

            // Refresh PR metadata (head SHA and current state) from GitHub
            Map<String, Object> prDetails = gitHubClient.getPullRequestDetails(
                    ctx.owner(), ctx.repoName(), ctx.pr().getPrNumber(), ctx.githubToken()
            );
            String latestHeadSha = extractHeadSha(prDetails);
            PullRequestStatus latestStatus = extractStatus(prDetails);

            // Retrieve real PR file patches & line numbers from GitHub
            ParsedPullRequestDiff parsedDiff = gitHubClient.getPullRequestDiff(
                    ctx.owner(), ctx.repoName(), ctx.pr().getPrNumber(), ctx.githubToken(), maxDiffChars
            );

            String systemPrompt = promptBuilder.buildSystemPrompt();
            String userPrompt = promptBuilder.buildUserPrompt(ctx.pr(), parsedDiff, customFocus);

            // Call Groq AI (throws AiServiceException on failures - never generates fake reviews)
            AiReviewPayload aiResult = groqClient.callGroq(systemPrompt, userPrompt);

            // Validate findings against actual PR diff to eliminate hallucinations
            ReviewFindingValidator.ValidationResult validationResult =
                    findingValidator.validate(aiResult.getFindings(), parsedDiff);

            String diffHash = sha256(parsedDiff.getRawDiffFingerprintSource() + "|" + (customFocus != null ? customFocus : ""));
            String finalCustomFocus = customFocus;

            return transactionTemplate.execute(status -> persistReview(
                    prId, userId, latestHeadSha, latestStatus, diffHash, finalCustomFocus, aiResult, validationResult
            ));
        } finally {
            inFlightPrAnalyses.remove(prId);
        }
    }

    private AnalysisContext loadAnalysisContext(Long prId, Long userId) {
        return transactionTemplate.execute(status -> {
            PullRequest pr = pullRequestRepository.findById(prId)
                    .orElseThrow(() -> new ResourceNotFoundException("Pull Request not found with id: " + prId));

            RepositoryEntity repo = pr.getRepository();
            if (!repo.getUser().getId().equals(userId)) {
                throw new AccessDeniedException("You do not have permission to analyze this pull request");
            }

            // Touch fields needed outside transaction
            String owner = repo.getOwner();
            String repoName = repo.getName();
            GithubAccount account = githubAccountRepository.findByUserId(userId).orElse(null);
            String token = account != null ? account.getAccessToken() : null;

            return new AnalysisContext(pr, owner, repoName, token);
        });
    }

    private ReviewResponse persistReview(Long prId,
                                         Long userId,
                                         String latestHeadSha,
                                         PullRequestStatus latestStatus,
                                         String diffHash,
                                         String customFocus,
                                         AiReviewPayload aiResult,
                                         ReviewFindingValidator.ValidationResult validationResult) {
        PullRequest pr = pullRequestRepository.findById(prId)
                .orElseThrow(() -> new ResourceNotFoundException("Pull Request not found with id: " + prId));
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with id: " + userId));

        if (latestHeadSha != null) {
            pr.setHeadSha(latestHeadSha);
        }
        if (latestStatus != null) {
            pr.setStatus(latestStatus);
        }
        pullRequestRepository.save(pr);

        int nextRunNumber = codeReviewRepository.findMaxRunNumberByPullRequestId(prId) + 1;

        CodeReview review = new CodeReview();
        review.setPullRequest(pr);
        review.setReviewer(user);
        review.setRunNumber(nextRunNumber);
        review.setCommitSha(latestHeadSha != null ? latestHeadSha : pr.getHeadSha());
        review.setDiffHash(diffHash);
        review.setCustomFocus(customFocus);
        review.setScore(aiResult.getScore());
        review.setSummary(aiResult.getSummary());
        review.setStatus(ReviewStatus.COMPLETED);

        try {
            review.setStrengths(objectMapper.writeValueAsString(aiResult.getStrengths()));
            review.setImprovements(objectMapper.writeValueAsString(aiResult.getImprovements()));
            review.setWarnings(objectMapper.writeValueAsString(validationResult.warnings()));
        } catch (Exception e) {
            log.warn("Failed to serialize review list fields for PR #{}: {}", pr.getPrNumber(), e.getMessage());
            review.setStrengths("[]");
            review.setImprovements("[]");
            review.setWarnings("[]");
        }

        for (AiReviewPayload.AiFindingItem item : validationResult.verifiedFindings()) {
            ReviewFinding finding = new ReviewFinding();
            finding.setType(item.getType());
            finding.setSeverity(item.getSeverity());
            finding.setTitle(item.getTitle());
            finding.setDescription(item.getDescription());
            finding.setSuggestion(item.getSuggestion());
            finding.setFilePath(item.getFilePath());
            finding.setLineNumber(item.getLineNumber());
            review.addFinding(finding);
        }

        CodeReview saved = codeReviewRepository.save(review);

        activityService.record(
                user,
                "REVIEW_GENERATED",
                String.format("AI Code Review Run #%d completed for PR #%d (%s) with score %d/10 (%d verified findings)",
                        saved.getRunNumber(), pr.getPrNumber(), pr.getTitle(), saved.getScore(), saved.getFindings().size())
        );

        log.info("Saved CodeReview id={} runNumber={} prId={} score={}/10 findings={} warnings={}",
                saved.getId(), saved.getRunNumber(), prId, saved.getScore(),
                saved.getFindings().size(), validationResult.warnings().size());

        return reviewMapper.toResponse(saved);
    }

    @Transactional(readOnly = true)
    public ReviewResponse getReviewById(Long reviewId, Long userId) {
        CodeReview review = codeReviewRepository.findById(reviewId)
                .orElseThrow(() -> new ResourceNotFoundException("Review not found with id: " + reviewId));

        Long repoOwnerId = review.getPullRequest().getRepository().getUser().getId();
        if (!repoOwnerId.equals(userId) && !review.getReviewer().getId().equals(userId)) {
            throw new AccessDeniedException("You do not have permission to view this code review");
        }
        return reviewMapper.toResponse(review);
    }

    @Transactional(readOnly = true)
    public List<ReviewResponse> getReviewsByPullRequestId(Long prId, Long userId) {
        PullRequest pr = pullRequestRepository.findById(prId)
                .orElseThrow(() -> new ResourceNotFoundException("Pull Request not found with id: " + prId));

        if (!pr.getRepository().getUser().getId().equals(userId)) {
            throw new AccessDeniedException("You do not have permission to view reviews for this pull request");
        }

        List<CodeReview> reviews = codeReviewRepository.findByPullRequestIdOrderByRunNumberDescCreatedAtDesc(prId);
        return reviews.stream().map(reviewMapper::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public List<ReviewResponse> getRecentReviews(Long userId) {
        List<CodeReview> reviews = codeReviewRepository.findByReviewerIdOrderByCreatedAtDesc(userId);
        return reviews.stream().map(reviewMapper::toResponse).toList();
    }

    @SuppressWarnings("unchecked")
    private String extractHeadSha(Map<String, Object> prDetails) {
        if (prDetails == null) {
            return null;
        }
        Object headObj = prDetails.get("head");
        if (headObj instanceof Map<?, ?> headMap) {
            Object sha = headMap.get("sha");
            if (sha != null) {
                return String.valueOf(sha);
            }
        }
        return null;
    }

    private PullRequestStatus extractStatus(Map<String, Object> prDetails) {
        if (prDetails == null) {
            return null;
        }
        if (prDetails.get("merged_at") != null) {
            return PullRequestStatus.MERGED;
        }
        Object state = prDetails.get("state");
        if (state != null && "closed".equalsIgnoreCase(String.valueOf(state))) {
            return PullRequestStatus.CLOSED;
        }
        if (state != null && "open".equalsIgnoreCase(String.valueOf(state))) {
            return PullRequestStatus.OPEN;
        }
        return null;
    }

    private String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            return null;
        }
    }

    private record AnalysisContext(PullRequest pr, String owner, String repoName, String githubToken) {
    }
}
