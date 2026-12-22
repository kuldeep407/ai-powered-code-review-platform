package com.example.codereview.service;

import com.example.codereview.dto.pullrequest.PullRequestResponse;
import com.example.codereview.entity.CodeReview;
import com.example.codereview.entity.GithubAccount;
import com.example.codereview.entity.PullRequest;
import com.example.codereview.entity.RepositoryEntity;
import com.example.codereview.enums.PullRequestStatus;
import com.example.codereview.exception.ResourceNotFoundException;
import com.example.codereview.integration.github.GitHubClient;
import com.example.codereview.mapper.PullRequestMapper;
import com.example.codereview.repository.CodeReviewRepository;
import com.example.codereview.repository.GithubAccountRepository;
import com.example.codereview.repository.PullRequestRepository;
import com.example.codereview.repository.RepositoryEntityRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class PullRequestService {

    private static final Logger log = LoggerFactory.getLogger(PullRequestService.class);

    private final PullRequestRepository pullRequestRepository;
    private final RepositoryEntityRepository repositoryEntityRepository;
    private final CodeReviewRepository codeReviewRepository;
    private final GithubAccountRepository githubAccountRepository;
    private final GitHubClient gitHubClient;
    private final PullRequestMapper pullRequestMapper;
    private final ActivityService activityService;

    public PullRequestService(PullRequestRepository pullRequestRepository,
                              RepositoryEntityRepository repositoryEntityRepository,
                              CodeReviewRepository codeReviewRepository,
                              GithubAccountRepository githubAccountRepository,
                              GitHubClient gitHubClient,
                              PullRequestMapper pullRequestMapper,
                              ActivityService activityService) {
        this.pullRequestRepository = pullRequestRepository;
        this.repositoryEntityRepository = repositoryEntityRepository;
        this.codeReviewRepository = codeReviewRepository;
        this.githubAccountRepository = githubAccountRepository;
        this.gitHubClient = gitHubClient;
        this.pullRequestMapper = pullRequestMapper;
        this.activityService = activityService;
    }

    @Transactional(readOnly = true)
    public List<PullRequestResponse> getPullRequestsByRepo(Long repoId, Long userId) {
        RepositoryEntity repo = repositoryEntityRepository.findById(repoId)
                .orElseThrow(() -> new ResourceNotFoundException("Repository not found with id: " + repoId));
        verifyRepoOwnership(repo, userId);

        List<PullRequest> prs = pullRequestRepository.findByRepositoryId(repoId);
        return mapToResponses(prs);
    }

    @Transactional(readOnly = true)
    public List<PullRequestResponse> getAllPullRequestsForUser(Long userId) {
        List<RepositoryEntity> userRepos = repositoryEntityRepository.findByUserId(userId);
        List<PullRequest> allPrs = new ArrayList<>();
        for (RepositoryEntity repo : userRepos) {
            allPrs.addAll(pullRequestRepository.findByRepositoryId(repo.getId()));
        }
        return mapToResponses(allPrs);
    }

    @Transactional(readOnly = true)
    public PullRequestResponse getPullRequestById(Long prId, Long userId) {
        PullRequest pr = pullRequestRepository.findById(prId)
                .orElseThrow(() -> new ResourceNotFoundException("Pull Request not found with id: " + prId));
        verifyRepoOwnership(pr.getRepository(), userId);

        Optional<CodeReview> latestReview = codeReviewRepository.findFirstByPullRequestIdOrderByRunNumberDescCreatedAtDesc(pr.getId());
        long reviewCount = codeReviewRepository.countByPullRequestId(pr.getId());
        boolean hasReview = latestReview.isPresent();
        Integer score = latestReview.map(CodeReview::getScore).orElse(null);

        return pullRequestMapper.toResponse(pr, hasReview, score, reviewCount);
    }

    @Transactional
    @SuppressWarnings("unchecked")
    public List<PullRequestResponse> syncPullRequestsForRepo(Long repoId, Long userId) {
        RepositoryEntity repo = repositoryEntityRepository.findById(repoId)
                .orElseThrow(() -> new ResourceNotFoundException("Repository not found with id: " + repoId));
        verifyRepoOwnership(repo, userId);

        GithubAccount account = githubAccountRepository.findByUserId(userId).orElse(null);
        String token = account != null ? account.getAccessToken() : null;

        List<Map<String, Object>> externalPrs = gitHubClient.getPullRequests(repo.getOwner(), repo.getName(), token);

        for (Map<String, Object> prData : externalPrs) {
            Object numberObj = prData.get("number");
            if (!(numberObj instanceof Number numberVal)) {
                continue;
            }
            Integer prNumber = numberVal.intValue();
            String title = prData.get("title") != null ? String.valueOf(prData.get("title")) : "Pull Request #" + prNumber;
            String description = prData.get("body") != null ? String.valueOf(prData.get("body")) : null;
            String htmlUrl = prData.get("html_url") != null ? String.valueOf(prData.get("html_url")) : null;
            String stateStr = prData.get("state") != null ? String.valueOf(prData.get("state")) : "open";
            boolean merged = prData.get("merged_at") != null;

            Map<String, Object> userMap = (Map<String, Object>) prData.get("user");
            String author = userMap != null && userMap.get("login") != null
                    ? String.valueOf(userMap.get("login"))
                    : "unknown";

            Map<String, Object> headMap = (Map<String, Object>) prData.get("head");
            String sourceBranch = headMap != null && headMap.get("ref") != null
                    ? String.valueOf(headMap.get("ref"))
                    : null;
            String headSha = headMap != null && headMap.get("sha") != null
                    ? String.valueOf(headMap.get("sha"))
                    : null;

            Map<String, Object> baseMap = (Map<String, Object>) prData.get("base");
            String targetBranch = baseMap != null && baseMap.get("ref") != null
                    ? String.valueOf(baseMap.get("ref"))
                    : repo.getDefaultBranch();

            LocalDateTime githubCreatedAt = parseGithubTimestamp(prData.get("created_at"));

            PullRequest pr = pullRequestRepository.findByRepositoryIdAndPrNumber(repoId, prNumber)
                    .orElse(new PullRequest());

            pr.setRepository(repo);
            pr.setPrNumber(prNumber);
            pr.setTitle(truncate(title, 512));
            pr.setDescription(description);
            pr.setAuthor(author);
            pr.setSourceBranch(sourceBranch);
            pr.setTargetBranch(targetBranch);
            pr.setHeadSha(headSha);
            pr.setPrUrl(truncate(htmlUrl, 512));
            if (githubCreatedAt != null) {
                pr.setGithubCreatedAt(githubCreatedAt);
            }

            if (merged) {
                pr.setStatus(PullRequestStatus.MERGED);
            } else if ("closed".equalsIgnoreCase(stateStr)) {
                pr.setStatus(PullRequestStatus.CLOSED);
            } else {
                pr.setStatus(PullRequestStatus.OPEN);
            }

            pullRequestRepository.save(pr);
        }

        activityService.record(repo.getUser(), "PRS_SYNCED",
                String.format("Synced %d pull request(s) for repository: %s", externalPrs.size(), repo.getFullName()));
        log.info("Synced {} pull requests for repoId={} ({})", externalPrs.size(), repoId, repo.getFullName());

        List<PullRequest> updatedPrs = pullRequestRepository.findByRepositoryId(repoId);
        return mapToResponses(updatedPrs);
    }

    private void verifyRepoOwnership(RepositoryEntity repo, Long userId) {
        if (!repo.getUser().getId().equals(userId)) {
            throw new AccessDeniedException("You do not have permission to access this repository");
        }
    }

    private LocalDateTime parseGithubTimestamp(Object rawTimestamp) {
        if (rawTimestamp == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(String.valueOf(rawTimestamp))
                    .withOffsetSameInstant(ZoneOffset.UTC)
                    .toLocalDateTime();
        } catch (Exception e) {
            return null;
        }
    }

    private String truncate(String val, int maxLen) {
        if (val == null || val.length() <= maxLen) {
            return val;
        }
        return val.substring(0, maxLen);
    }

    private List<PullRequestResponse> mapToResponses(List<PullRequest> prs) {
        List<PullRequestResponse> list = new ArrayList<>();
        for (PullRequest pr : prs) {
            Optional<CodeReview> review = codeReviewRepository.findFirstByPullRequestIdOrderByRunNumberDescCreatedAtDesc(pr.getId());
            long reviewCount = codeReviewRepository.countByPullRequestId(pr.getId());
            boolean hasReview = review.isPresent();
            Integer score = review.map(CodeReview::getScore).orElse(null);
            list.add(pullRequestMapper.toResponse(pr, hasReview, score, reviewCount));
        }
        return list;
    }
}
