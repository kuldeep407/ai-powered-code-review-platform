package com.example.codereview.service;

import com.example.codereview.dto.repository.ConnectGithubRequest;
import com.example.codereview.dto.user.UserResponse;
import com.example.codereview.entity.GithubAccount;
import com.example.codereview.entity.User;
import com.example.codereview.enums.RoleType;
import com.example.codereview.exception.BadRequestException;
import com.example.codereview.integration.github.GitHubClient;
import com.example.codereview.mapper.RepositoryMapper;
import com.example.codereview.mapper.UserMapper;
import com.example.codereview.repository.GithubAccountRepository;
import com.example.codereview.repository.PullRequestRepository;
import com.example.codereview.repository.RepositoryEntityRepository;
import com.example.codereview.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class GithubServiceTest {

    @Mock private GithubAccountRepository githubAccountRepository;
    @Mock private UserRepository userRepository;
    @Mock private RepositoryEntityRepository repositoryEntityRepository;
    @Mock private PullRequestRepository pullRequestRepository;
    @Mock private GitHubClient gitHubClient;
    @Mock private ActivityService activityService;

    private GithubService githubService;

    @BeforeEach
    void setUp() {
        githubService = new GithubService(
                githubAccountRepository,
                userRepository,
                repositoryEntityRepository,
                pullRequestRepository,
                gitHubClient,
                new RepositoryMapper(),
                new UserMapper(),
                activityService
        );
    }

    @Test
    void connectAccountAuthenticatesWithGithubAndReturnsSanitizedUserResponse() {
        User user = new User(1L, "Alex", "alex@example.com", "hashed", RoleType.DEVELOPER);
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(gitHubClient.getUserProfile("ghp_real_pat_123456")).thenReturn(Map.of(
                "login", "alex-gh",
                "id", 98765,
                "avatar_url", "https://avatars.githubusercontent.com/u/98765"
        ));
        when(githubAccountRepository.findByUserId(1L)).thenReturn(Optional.empty());
        when(githubAccountRepository.save(any(GithubAccount.class))).thenAnswer(inv -> inv.getArgument(0));
        when(gitHubClient.getUserRepositories("ghp_real_pat_123456")).thenReturn(List.of());

        UserResponse res = githubService.connectAccount(1L, new ConnectGithubRequest("ghp_real_pat_123456", null));

        assertTrue(res.isGithubConnected());
        assertEquals("alex-gh", res.getGithubUsername());
        verify(githubAccountRepository).save(argThat(acc -> "ghp_real_pat_123456".equals(acc.getAccessToken())));
    }

    @Test
    void connectAccountRejectsMismatchedUsername() {
        User user = new User(1L, "Alex", "alex@example.com", "hashed", RoleType.DEVELOPER);
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(gitHubClient.getUserProfile("ghp_real_pat_123456")).thenReturn(Map.of(
                "login", "real-owner",
                "id", 98765
        ));

        assertThrows(BadRequestException.class,
                () -> githubService.connectAccount(1L, new ConnectGithubRequest("ghp_real_pat_123456", "wrong-user")));
        verify(githubAccountRepository, never()).save(any());
    }

    @Test
    void syncRepositoriesFailsWhenGithubNotConnected() {
        User user = new User(1L, "Alex", "alex@example.com", "hashed", RoleType.DEVELOPER);
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(githubAccountRepository.findByUserId(1L)).thenReturn(Optional.empty());

        assertThrows(BadRequestException.class, () -> githubService.syncRepositories(1L));
    }
}
