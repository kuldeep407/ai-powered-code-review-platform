package com.example.codereview.controller;

import com.example.codereview.config.SecurityConfig;
import com.example.codereview.dto.review.ReviewResponse;
import com.example.codereview.entity.User;
import com.example.codereview.enums.ReviewStatus;
import com.example.codereview.enums.RoleType;
import com.example.codereview.exception.AiServiceException;
import com.example.codereview.exception.ConflictException;
import com.example.codereview.security.CustomUserDetails;
import com.example.codereview.security.CustomUserDetailsService;
import com.example.codereview.security.JwtUtils;
import com.example.codereview.service.CodeReviewService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(ReviewController.class)
@Import(SecurityConfig.class)
class ReviewControllerWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private CodeReviewService codeReviewService;

    @MockBean
    private CustomUserDetailsService customUserDetailsService;

    @MockBean
    private JwtUtils jwtUtils;

    private CustomUserDetails testPrincipal() {
        User userEntity = new User(1L, "Dev", "dev@codereview.ai", "hashed", RoleType.DEVELOPER);
        return new CustomUserDetails(userEntity);
    }

    @Test
    void analyzePullRequestReturnsCreatedWithWarnings() throws Exception {
        ReviewResponse response = new ReviewResponse();
        response.setId(10L);
        response.setRunNumber(2);
        response.setScore(8);
        response.setSummary("Verified summary");
        response.setStatus(ReviewStatus.COMPLETED);
        response.setWarnings(List.of("Filtered 1 unverified finding"));

        when(codeReviewService.analyzePullRequest(eq(5L), eq(1L), any())).thenReturn(response);

        mockMvc.perform(post("/api/pull-requests/5/analyze")
                        .with(user(testPrincipal()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customFocus\":\"security\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.runNumber").value(2))
                .andExpect(jsonPath("$.data.warnings[0]").value("Filtered 1 unverified finding"));
    }

    @Test
    void analyzePullRequestReturns429WithRetryAfterOnRateLimit() throws Exception {
        when(codeReviewService.analyzePullRequest(eq(5L), eq(1L), any()))
                .thenThrow(new AiServiceException(HttpStatus.TOO_MANY_REQUESTS, "GROQ_RATE_LIMIT",
                        "Groq AI rate limit reached (429).", 20));

        mockMvc.perform(post("/api/pull-requests/5/analyze")
                        .with(user(testPrincipal()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "20"))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data.errorCode").value("GROQ_RATE_LIMIT"));
    }

    @Test
    void analyzePullRequestReturns409WhenConcurrentRunInProgress() throws Exception {
        when(codeReviewService.analyzePullRequest(eq(5L), eq(1L), any()))
                .thenThrow(new ConflictException("An AI code review analysis is already in progress"));

        mockMvc.perform(post("/api/pull-requests/5/analyze")
                        .with(user(testPrincipal()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false));
    }
}
