package com.example.codereview.integration.groq;

import com.example.codereview.dto.review.AiReviewPayload;
import com.example.codereview.enums.FindingSeverity;
import com.example.codereview.enums.FindingType;
import com.example.codereview.exception.AiServiceException;
import com.example.codereview.security.SensitiveDataMasker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Component
public class GroqClient {

    private static final Logger log = LoggerFactory.getLogger(GroqClient.class);

    private final String apiKey;
    private final String model;
    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    @Autowired
    public GroqClient(ObjectMapper objectMapper,
                      @Value("${app.groq.api-key:}") String apiKey,
                      @Value("${app.groq.model:llama-3.3-70b-versatile}") String model,
                      @Value("${app.groq.base-url:https://api.groq.com/openai/v1}") String baseUrl,
                      @Value("${app.groq.connect-timeout-ms:10000}") int connectTimeoutMs,
                      @Value("${app.groq.read-timeout-ms:60000}") int readTimeoutMs) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(connectTimeoutMs);
        requestFactory.setReadTimeout(readTimeoutMs);

        this.objectMapper = objectMapper;
        this.apiKey = apiKey;
        this.model = model;
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .build();
    }

    /**
     * Package-private constructor for unit testing with MockRestServiceServer.
     */
    GroqClient(RestClient restClient, ObjectMapper objectMapper, String apiKey, String model) {
        this.restClient = restClient;
        this.objectMapper = objectMapper;
        this.apiKey = apiKey;
        this.model = model;
    }

    public AiReviewPayload callGroq(String systemPrompt, String userPrompt) {
        if (apiKey == null || apiKey.isBlank() || apiKey.contains("your_groq_api_key")) {
            throw new AiServiceException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "GROQ_NOT_CONFIGURED",
                    "Groq AI service is not configured. Set a valid GROQ_API_KEY in the server environment."
            );
        }

        Map<String, Object> requestBody = Map.of(
                "model", model,
                "messages", List.of(
                        Map.of("role", "system", "content", systemPrompt),
                        Map.of("role", "user", "content", userPrompt)
                ),
                "temperature", 0.1,
                "response_format", Map.of("type", "json_object")
        );

        try {
            log.info("Sending code review analysis request to Groq model={}", model);
            String rawResponse = restClient.post()
                    .uri("/chat/completions")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey.trim())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(requestBody)
                    .retrieve()
                    .body(String.class);

            return parseGroqResponse(rawResponse);
        } catch (AiServiceException e) {
            throw e;
        } catch (HttpStatusCodeException e) {
            throw mapHttpException(e);
        } catch (ResourceAccessException e) {
            log.error("Groq AI request timed out or network failed: {}", SensitiveDataMasker.redact(e.getMessage()));
            throw new AiServiceException(
                    HttpStatus.GATEWAY_TIMEOUT,
                    "GROQ_TIMEOUT",
                    "Groq AI analysis timed out or failed to connect. Please try again in a moment.",
                    null,
                    e
            );
        } catch (Exception e) {
            log.error("Unexpected error during Groq AI call: {}", SensitiveDataMasker.redact(e.getMessage()), e);
            throw new AiServiceException(
                    HttpStatus.BAD_GATEWAY,
                    "GROQ_UNEXPECTED_ERROR",
                    "Groq AI analysis failed due to an unexpected upstream error."
            );
        }
    }

    private AiServiceException mapHttpException(HttpStatusCodeException ex) {
        int status = ex.getStatusCode().value();
        String body = ex.getResponseBodyAsString();
        String groqErrorMsg = extractErrorMessage(body);
        String lower = (groqErrorMsg != null ? groqErrorMsg : body).toLowerCase(Locale.ROOT);

        log.warn("Groq API HTTP error: status={}, message={}", status, SensitiveDataMasker.redact(groqErrorMsg));

        if (status == 429) {
            Integer retryAfter = parseRetryAfter(ex.getResponseHeaders());
            if (lower.contains("quota") || lower.contains("billing") || lower.contains("exceeded your current")) {
                return new AiServiceException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "GROQ_QUOTA_EXHAUSTED",
                        "Groq AI quota has been exhausted. Check your Groq plan/credits or try again later.",
                        retryAfter
                );
            }
            String retryHint = retryAfter != null ? String.format(" Please retry after %d seconds.", retryAfter) : " Please wait briefly and try again.";
            return new AiServiceException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "GROQ_RATE_LIMIT",
                    "Groq AI rate limit reached (429)." + retryHint,
                    retryAfter
            );
        }

        if (status == 401 || status == 403) {
            return new AiServiceException(
                    HttpStatus.BAD_GATEWAY,
                    "GROQ_AUTH_FAILED",
                    "Groq AI authentication failed. Please verify the configured GROQ_API_KEY."
            );
        }

        if (status == 400 || status == 413) {
            if (lower.contains("context_length") || lower.contains("too large") || lower.contains("tokens")) {
                return new AiServiceException(
                        HttpStatus.BAD_REQUEST,
                        "GROQ_CONTEXT_TOO_LARGE",
                        "Pull request diff is too large for the Groq AI model context window."
                );
            }
            return new AiServiceException(
                    HttpStatus.BAD_REQUEST,
                    "GROQ_BAD_REQUEST",
                    "Groq AI rejected the review request: " + SensitiveDataMasker.redact(groqErrorMsg != null ? groqErrorMsg : "Invalid request")
            );
        }

        return new AiServiceException(
                HttpStatus.BAD_GATEWAY,
                "GROQ_UPSTREAM_ERROR",
                String.format("Groq AI service returned an error (HTTP %d). Please retry shortly.", status)
        );
    }

    private AiReviewPayload parseGroqResponse(String rawResponse) {
        if (rawResponse == null || rawResponse.isBlank()) {
            throw new AiServiceException(
                    HttpStatus.BAD_GATEWAY,
                    "GROQ_EMPTY_RESPONSE",
                    "Groq AI returned an empty response."
            );
        }

        try {
            JsonNode root = objectMapper.readTree(rawResponse);
            JsonNode choices = root.path("choices");
            if (!choices.isArray() || choices.isEmpty()) {
                throw new AiServiceException(
                        HttpStatus.BAD_GATEWAY,
                        "GROQ_UNEXPECTED_RESPONSE",
                        "Groq AI response did not contain any completion choices."
                );
            }

            JsonNode contentNode = choices.get(0).path("message").path("content");
            if (contentNode.isMissingNode() || contentNode.isNull() || contentNode.asText().isBlank()) {
                throw new AiServiceException(
                        HttpStatus.BAD_GATEWAY,
                        "GROQ_EMPTY_CONTENT",
                        "Groq AI returned empty review content."
                );
            }

            String cleanedJson = stripMarkdownCodeFences(contentNode.asText());
            JsonNode payloadNode = objectMapper.readTree(cleanedJson);
            if (!payloadNode.isObject()) {
                throw new AiServiceException(
                        HttpStatus.BAD_GATEWAY,
                        "GROQ_INVALID_JSON",
                        "Groq AI response was not a valid JSON object."
                );
            }

            return mapPayloadNode(payloadNode);
        } catch (AiServiceException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Failed to parse Groq JSON response: {}", e.getMessage());
            throw new AiServiceException(
                    HttpStatus.BAD_GATEWAY,
                    "GROQ_INVALID_JSON",
                    "Groq AI returned malformed or unexpected JSON. Please retry the analysis.",
                    null,
                    e
            );
        }
    }

    private AiReviewPayload mapPayloadNode(JsonNode node) {
        String summary = node.path("summary").asText("").trim();
        if (summary.isEmpty()) {
            throw new AiServiceException(
                    HttpStatus.BAD_GATEWAY,
                    "GROQ_INCOMPLETE_RESPONSE",
                    "Groq AI response is missing the required review summary."
            );
        }

        JsonNode scoreNode = node.path("score");
        if (!scoreNode.isNumber()) {
            throw new AiServiceException(
                    HttpStatus.BAD_GATEWAY,
                    "GROQ_INCOMPLETE_RESPONSE",
                    "Groq AI response is missing a valid numeric quality score."
            );
        }
        int score = Math.max(1, Math.min(10, scoreNode.asInt()));

        AiReviewPayload payload = new AiReviewPayload();
        payload.setSummary(summary);
        payload.setScore(score);
        payload.setStrengths(readStringArray(node.path("strengths")));
        payload.setImprovements(readStringArray(node.path("improvements")));

        List<AiReviewPayload.AiFindingItem> findings = new ArrayList<>();
        JsonNode findingsNode = node.path("findings");
        if (!findingsNode.isMissingNode() && !findingsNode.isNull()) {
            if (!findingsNode.isArray()) {
                throw new AiServiceException(
                        HttpStatus.BAD_GATEWAY,
                        "GROQ_INCOMPLETE_RESPONSE",
                        "Groq AI response contained an invalid findings structure."
                );
            }
            for (JsonNode itemNode : findingsNode) {
                if (!itemNode.isObject()) {
                    continue;
                }
                String title = itemNode.path("title").asText("").trim();
                String description = itemNode.path("description").asText("").trim();
                if (title.isEmpty() || description.isEmpty()) {
                    continue;
                }

                AiReviewPayload.AiFindingItem item = new AiReviewPayload.AiFindingItem();
                item.setType(parseFindingType(itemNode.path("type").asText("CODE_QUALITY")));
                item.setSeverity(parseFindingSeverity(itemNode.path("severity").asText("MEDIUM")));
                item.setTitle(title);
                item.setDescription(description);
                item.setSuggestion(itemNode.path("suggestion").asText("").trim());

                String filePath = itemNode.path("filePath").isNull() ? null : itemNode.path("filePath").asText(null);
                item.setFilePath(filePath != null && !filePath.isBlank() ? filePath.trim() : null);

                JsonNode lineNode = itemNode.path("lineNumber");
                if (lineNode.isNumber()) {
                    item.setLineNumber(lineNode.asInt());
                } else if (lineNode.isTextual() && lineNode.asText().trim().matches("\\d+")) {
                    item.setLineNumber(Integer.parseInt(lineNode.asText().trim()));
                } else {
                    item.setLineNumber(null);
                }

                findings.add(item);
            }
        }
        payload.setFindings(findings);
        return payload;
    }

    private List<String> readStringArray(JsonNode arrayNode) {
        List<String> list = new ArrayList<>();
        if (arrayNode != null && arrayNode.isArray()) {
            for (JsonNode elem : arrayNode) {
                String text = elem.asText("").trim();
                if (!text.isEmpty()) {
                    list.add(text);
                }
            }
        }
        return list;
    }

    private FindingType parseFindingType(String raw) {
        String normalized = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        return switch (normalized) {
            case "BUG", "BUGS", "DEFECT", "ERROR" -> FindingType.BUG;
            case "SECURITY", "VULNERABILITY" -> FindingType.SECURITY;
            case "PERFORMANCE", "PERF" -> FindingType.PERFORMANCE;
            case "MAINTAINABILITY", "DESIGN", "REFACTOR" -> FindingType.MAINTAINABILITY;
            default -> FindingType.CODE_QUALITY;
        };
    }

    private FindingSeverity parseFindingSeverity(String raw) {
        String normalized = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "CRITICAL", "BLOCKER" -> FindingSeverity.CRITICAL;
            case "HIGH", "MAJOR" -> FindingSeverity.HIGH;
            case "LOW", "MINOR", "INFO" -> FindingSeverity.LOW;
            default -> FindingSeverity.MEDIUM;
        };
    }

    private String stripMarkdownCodeFences(String content) {
        String trimmed = content.trim();
        if (trimmed.startsWith("```")) {
            int firstNewline = trimmed.indexOf('\n');
            if (firstNewline > 0) {
                trimmed = trimmed.substring(firstNewline + 1);
            }
            if (trimmed.endsWith("```")) {
                trimmed = trimmed.substring(0, trimmed.length() - 3);
            }
        }
        return trimmed.trim();
    }

    private Integer parseRetryAfter(HttpHeaders headers) {
        if (headers == null) {
            return null;
        }
        String value = headers.getFirst("Retry-After");
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Math.max(1, (int) Math.ceil(Double.parseDouble(value.trim())));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String extractErrorMessage(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode errorMsg = root.path("error").path("message");
            if (!errorMsg.isMissingNode() && !errorMsg.asText().isBlank()) {
                return errorMsg.asText();
            }
            if (root.hasNonNull("message")) {
                return root.get("message").asText();
            }
        } catch (Exception ignored) {
            // Fall through
        }
        return body.length() > 250 ? body.substring(0, 250) : body;
    }
}
