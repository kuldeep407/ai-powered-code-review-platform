package com.example.codereview.service;

import com.example.codereview.dto.repository.ConnectGithubRequest;
import com.example.codereview.dto.repository.RepositoryResponse;
import com.example.codereview.dto.user.UserResponse;
import com.example.codereview.entity.GithubAccount;
import com.example.codereview.entity.PullRequest;
import com.example.codereview.entity.RepositoryEntity;
import com.example.codereview.entity.User;
import com.example.codereview.enums.PullRequestStatus;
import com.example.codereview.exception.BadRequestException;
import com.example.codereview.exception.ResourceNotFoundException;
import com.example.codereview.integration.github.GitHubClient;
import com.example.codereview.mapper.RepositoryMapper;
import com.example.codereview.mapper.UserMapper;
import com.example.codereview.repository.GithubAccountRepository;
import com.example.codereview.repository.PullRequestRepository;
import com.example.codereview.repository.RepositoryEntityRepository;
import com.example.codereview.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
public class GithubService {

    private static final Logger log = LoggerFactory.getLogger(GithubService.class);

    private final GithubAccountRepository githubAccountRepository;
    private final UserRepository userRepository;
    private final RepositoryEntityRepository repositoryEntityRepository;
    private final PullRequestRepository pullRequestRepository;
    private final GitHubClient gitHubClient;
    private final RepositoryMapper repositoryMapper;
    private final UserMapper userMapper;
    private final ActivityService activityService;

    public GithubService(GithubAccountRepository githubAccountRepository,
                         UserRepository userRepository,
                         RepositoryEntityRepository repositoryEntityRepository,
                         PullRequestRepository pullRequestRepository,
                         GitHubClient gitHubClient,
                         RepositoryMapper repositoryMapper,
                         UserMapper userMapper,
                         ActivityService activityService) {
        this.githubAccountRepository = githubAccountRepository;
        this.userRepository = userRepository;
        this.repositoryEntityRepository = repositoryEntityRepository;
        this.pullRequestRepository = pullRequestRepository;
        this.gitHubClient = gitHubClient;
        this.repositoryMapper = repositoryMapper;
        this.userMapper = userMapper;
        this.activityService = activityService;
    }

    @Transactional
    public UserResponse connectAccount(Long userId, ConnectGithubRequest request) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + userId));

        String rawToken = request.getToken().trim();
        Map<String, Object> profile = gitHubClient.getUserProfile(rawToken);

        String verifiedLogin = String.valueOf(profile.get("login"));
        if (request.getUsername() != null && !request.getUsername().isBlank()) {
            String requestedUsername = request.getUsername().trim();
            if (!verifiedLogin.equalsIgnoreCase(requestedUsername)) {
                throw new BadRequestException(
                        String.format("Provided GitHub username '@%s' does not match the token owner '@%s'.",
                                requestedUsername, verifiedLogin)
                );
            }
        }

        String avatar = profile.get("avatar_url") != null ? String.valueOf(profile.get("avatar_url")) : null;
        String githubId = profile.get("id") != null ? String.valueOf(profile.get("id")) : null;

        GithubAccount account = githubAccountRepository.findByUserId(userId)
                .orElse(new GithubAccount());

        account.setUser(user);
        account.setAccessToken(rawToken);
        account.setGithubUsername(verifiedLogin);
        account.setAvatarUrl(avatar);
        account.setGithubId(githubId);

        GithubAccount saved = githubAccountRepository.save(account);
        activityService.record(user, "GITHUB_CONNECTED", "Connected GitHub account: @" + verifiedLogin);
        log.info("Connected GitHub account '{}' for userId={}", verifiedLogin, userId);

        syncRepositoriesInternal(user, rawToken);

        return userMapper.toResponse(user, saved);
    }

    @Transactional
    public void disconnectAccount(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + userId));

        githubAccountRepository.deleteByUserId(userId);
        activityService.record(user, "GITHUB_DISCONNECTED", "Disconnected GitHub integration");
        log.info("Disconnected GitHub account for userId={}", userId);
    }

    @Transactional
    public List<RepositoryResponse> syncRepositories(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + userId));

        GithubAccount account = githubAccountRepository.findByUserId(userId)
                .orElseThrow(() -> new BadRequestException(
                        "No GitHub account connected. Please connect your GitHub Personal Access Token first."
                ));

        String token = account.getAccessToken();
        if (token == null || token.isBlank()) {
            throw new BadRequestException("Stored GitHub token is missing. Please reconnect your GitHub account.");
        }

        return syncRepositoriesInternal(user, token);
    }

    @SuppressWarnings("unchecked")
    private List<RepositoryResponse> syncRepositoriesInternal(User user, String token) {
        List<Map<String, Object>> externalRepos = gitHubClient.getUserRepositories(token);
        List<RepositoryResponse> responses = new ArrayList<>();

        for (Map<String, Object> repoData : externalRepos) {
            String fullName = repoData.get("full_name") != null ? String.valueOf(repoData.get("full_name")) : null;
            String name = repoData.get("name") != null ? String.valueOf(repoData.get("name")) : null;
            if (fullName == null || name == null) {
                continue;
            }
            String description = repoData.get("description") != null ? String.valueOf(repoData.get("description")) : null;
            String defaultBranch = repoData.get("default_branch") != null ? String.valueOf(repoData.get("default_branch")) : "main";
            String cloneUrl = repoData.get("clone_url") != null ? String.valueOf(repoData.get("clone_url")) : null;
            boolean isPrivate = Boolean.TRUE.equals(repoData.get("private"));

            Map<String, Object> ownerMap = (Map<String, Object>) repoData.get("owner");
            String owner = ownerMap != null && ownerMap.get("login") != null
                    ? String.valueOf(ownerMap.get("login"))
                    : fullName.split("/")[0];

            RepositoryEntity entity = repositoryEntityRepository
                    .findByUserIdAndFullName(user.getId(), fullName)
                    .orElse(new RepositoryEntity());

            entity.setUser(user);
            entity.setName(name);
            entity.setFullName(fullName);
            entity.setOwner(owner);
            entity.setDescription(description);
            entity.setDefaultBranch(defaultBranch);
            entity.setCloneUrl(cloneUrl);
            entity.setPrivate(isPrivate);

            RepositoryEntity saved = repositoryEntityRepository.save(entity);

            List<PullRequest> prs = pullRequestRepository.findByRepositoryId(saved.getId());
            long openCount = prs.stream().filter(p -> p.getStatus() == PullRequestStatus.OPEN).count();
            responses.add(repositoryMapper.toResponse(saved, openCount, prs.size()));
        }

        activityService.record(user, "REPOS_SYNCED", "Synchronized " + responses.size() + " repositories from GitHub");
        log.info("Synchronized {} GitHub repositories for userId={}", responses.size(), user.getId());
        return responses;
    }
}
