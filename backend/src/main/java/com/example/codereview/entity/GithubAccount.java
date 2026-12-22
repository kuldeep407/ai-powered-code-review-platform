package com.example.codereview.entity;

import com.example.codereview.security.EncryptedTokenConverter;
import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "github_accounts")
public class GithubAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    private User user;

    @Column(nullable = false)
    private String githubUsername;

    private String githubId;

    private String avatarUrl;

    @Convert(converter = EncryptedTokenConverter.class)
    @Column(columnDefinition = "TEXT")
    private String accessToken;

    @Column(nullable = false, updatable = false)
    private LocalDateTime connectedAt;

    public GithubAccount() {
    }

    @PrePersist
    protected void onCreate() {
        this.connectedAt = LocalDateTime.now();
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public User getUser() {
        return user;
    }

    public void setUser(User user) {
        this.user = user;
    }

    public String getGithubUsername() {
        return githubUsername;
    }

    public void setGithubUsername(String githubUsername) {
        this.githubUsername = githubUsername;
    }

    public String getGithubId() {
        return githubId;
    }

    public void setGithubId(String githubId) {
        this.githubId = githubId;
    }

    public String getAvatarUrl() {
        return avatarUrl;
    }

    public void setAvatarUrl(String avatarUrl) {
        this.avatarUrl = avatarUrl;
    }

    public String getAccessToken() {
        return accessToken;
    }

    public void setAccessToken(String accessToken) {
        this.accessToken = accessToken;
    }

    public LocalDateTime getConnectedAt() {
        return connectedAt;
    }

    public void setConnectedAt(LocalDateTime connectedAt) {
        this.connectedAt = connectedAt;
    }

    @Override
    public String toString() {
        return "GithubAccount{id=" + id + ", githubUsername='" + githubUsername + "', githubId='" + githubId + "'}";
    }
}
