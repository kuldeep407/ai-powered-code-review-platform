package com.example.codereview.dto.repository;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public class AddRepositoryRequest {

    @NotBlank(message = "Repository name is required")
    @Size(max = 100, message = "Repository name cannot exceed 100 characters")
    private String name;

    @NotBlank(message = "Full repository name is required (owner/repo)")
    @Pattern(regexp = "^[A-Za-z0-9._-]+/[A-Za-z0-9._-]+$", message = "Full repository name must be in 'owner/repo' format")
    @Size(max = 200, message = "Full repository name cannot exceed 200 characters")
    private String fullName;

    @NotBlank(message = "Owner is required")
    @Size(max = 100, message = "Owner cannot exceed 100 characters")
    private String owner;

    @Size(max = 2000, message = "Description cannot exceed 2000 characters")
    private String description;

    private String defaultBranch;

    private String cloneUrl;

    private boolean isPrivate;

    public AddRepositoryRequest() {
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getFullName() {
        return fullName;
    }

    public void setFullName(String fullName) {
        this.fullName = fullName;
    }

    public String getOwner() {
        return owner;
    }

    public void setOwner(String owner) {
        this.owner = owner;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getDefaultBranch() {
        return defaultBranch;
    }

    public void setDefaultBranch(String defaultBranch) {
        this.defaultBranch = defaultBranch;
    }

    public String getCloneUrl() {
        return cloneUrl;
    }

    public void setCloneUrl(String cloneUrl) {
        this.cloneUrl = cloneUrl;
    }

    public boolean isPrivate() {
        return isPrivate;
    }

    public void setPrivate(boolean aPrivate) {
        isPrivate = aPrivate;
    }
}
