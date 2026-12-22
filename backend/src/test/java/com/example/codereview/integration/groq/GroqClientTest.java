package com.example.codereview.integration.groq;

import com.example.codereview.dto.review.AiReviewPayload;
import com.example.codereview.enums.FindingSeverity;
import com.example.codereview.enums.FindingType;
import com.example.codereview.exception.AiServiceException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.net.SocketTimeoutException;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class GroqClientTest {

    private ObjectMapper objectMapper;
    private RestClient.Builder builder;
    private MockRestServiceServer mockServer;
    private GroqClient groqClient;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        builder = RestClient.builder().baseUrl("https://api.groq.com/openai/v1");
        mockServer = MockRestServiceServer.bindTo(builder).build();
        groqClient = new GroqClient(builder.build(), objectMapper, "gsk_test_valid_key_123456", "llama-3.3-70b-versatile");
    }

    @Test
    void throwsWhenApiKeyIsMissingOrPlaceholder() {
        GroqClient unconfigured = new GroqClient(builder.build(), objectMapper, "your_groq_api_key", "llama-3.3-70b-versatile");
        AiServiceException ex = assertThrows(AiServiceException.class,
                () -> unconfigured.callGroq("sys", "user"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());
        assertEquals("GROQ_NOT_CONFIGURED", ex.getErrorCode());
    }

    @Test
    void parsesValidMarkdownFencedJsonResponse() {
        String aiJson = """
                ```json
                {
                  "summary": "Clean refactor with one security issue.",
                  "score": 7,
                  "strengths": ["Clear naming"],
                  "improvements": ["Validate input"],
                  "findings": [
                    {
                      "type": "SECURITY",
                      "severity": "HIGH",
                      "title": "Unvalidated email input",
                      "description": "Email is persisted without validation.",
                      "suggestion": "Add @Email annotation.",
                      "filePath": "src/User.java",
                      "lineNumber": 12
                    }
                  ]
                }
                ```
                """;
        String groqEnvelope = wrapChoiceContent(aiJson);

        mockServer.expect(requestTo("https://api.groq.com/openai/v1/chat/completions"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(groqEnvelope, MediaType.APPLICATION_JSON));

        AiReviewPayload payload = groqClient.callGroq("sys", "user");
        mockServer.verify();

        assertEquals(7, payload.getScore());
        assertEquals("Clean refactor with one security issue.", payload.getSummary());
        assertEquals(1, payload.getFindings().size());
        assertEquals(FindingType.SECURITY, payload.getFindings().get(0).getType());
        assertEquals(FindingSeverity.HIGH, payload.getFindings().get(0).getSeverity());
        assertEquals(12, payload.getFindings().get(0).getLineNumber());
    }

    @Test
    void handlesRateLimit429WithRetryAfterHeader() {
        HttpHeaders headers = new HttpHeaders();
        headers.add("Retry-After", "15");
        String body = "{\"error\":{\"message\":\"Rate limit reached for requests per minute\"}}";

        mockServer.expect(requestTo("https://api.groq.com/openai/v1/chat/completions"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS)
                        .headers(headers)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(body));

        AiServiceException ex = assertThrows(AiServiceException.class, () -> groqClient.callGroq("sys", "user"));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.getStatus());
        assertEquals("GROQ_RATE_LIMIT", ex.getErrorCode());
        assertEquals(15, ex.getRetryAfterSeconds());
    }

    @Test
    void handlesQuotaExhaustion429() {
        String body = "{\"error\":{\"message\":\"You exceeded your current quota, please check your plan and billing.\"}}";

        mockServer.expect(requestTo("https://api.groq.com/openai/v1/chat/completions"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(body));

        AiServiceException ex = assertThrows(AiServiceException.class, () -> groqClient.callGroq("sys", "user"));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.getStatus());
        assertEquals("GROQ_QUOTA_EXHAUSTED", ex.getErrorCode());
    }

    @Test
    void handlesInvalidJsonFromGroqWithoutFakeFallback() {
        String groqEnvelope = wrapChoiceContent("NOT VALID JSON AT ALL");

        mockServer.expect(requestTo("https://api.groq.com/openai/v1/chat/completions"))
                .andRespond(withSuccess(groqEnvelope, MediaType.APPLICATION_JSON));

        AiServiceException ex = assertThrows(AiServiceException.class, () -> groqClient.callGroq("sys", "user"));
        assertEquals(HttpStatus.BAD_GATEWAY, ex.getStatus());
        assertEquals("GROQ_INVALID_JSON", ex.getErrorCode());
    }

    @Test
    void handlesIncompleteJsonMissingScore() {
        String groqEnvelope = wrapChoiceContent("{\"summary\":\"Only summary\"}");

        mockServer.expect(requestTo("https://api.groq.com/openai/v1/chat/completions"))
                .andRespond(withSuccess(groqEnvelope, MediaType.APPLICATION_JSON));

        AiServiceException ex = assertThrows(AiServiceException.class, () -> groqClient.callGroq("sys", "user"));
        assertEquals("GROQ_INCOMPLETE_RESPONSE", ex.getErrorCode());
    }

    @Test
    void handlesTimeoutAsGatewayTimeout() {
        mockServer.expect(requestTo("https://api.groq.com/openai/v1/chat/completions"))
                .andRespond(request -> {
                    throw new ResourceAccessException("Read timed out", new SocketTimeoutException("Read timed out"));
                });

        AiServiceException ex = assertThrows(AiServiceException.class, () -> groqClient.callGroq("sys", "user"));
        assertEquals(HttpStatus.GATEWAY_TIMEOUT, ex.getStatus());
        assertEquals("GROQ_TIMEOUT", ex.getErrorCode());
    }

    private String wrapChoiceContent(String content) {
        try {
            return objectMapper.writeValueAsString(
                    java.util.Map.of("choices", java.util.List.of(
                            java.util.Map.of("message", java.util.Map.of("content", content))
                    ))
            );
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
