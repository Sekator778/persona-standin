package io.github.sekator778.personastandin.service.llm;

import io.github.sekator778.personastandin.domain.ResponseStyle;
import io.github.sekator778.personastandin.domain.ResponseTone;
import io.github.sekator778.personastandin.service.llm.dto.DeepSeekChatRequest;
import io.github.sekator778.personastandin.service.llm.dto.DeepSeekChatResponse;
import io.github.sekator778.personastandin.service.llm.dto.ResponseChoice;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;

/**
 * Minimal LLM client for the orchestrator.
 * Prompt/context/personalization logic is handled upstream.
 */
@Service
public class EnhancedLlmService {

    private static final Logger log = LoggerFactory.getLogger(EnhancedLlmService.class);

    private final WebClient deepSeekWebClient;

    @Value("${llm.logging.downstream.payload.enabled:false}")
    private boolean downstreamPayloadLoggingEnabled;

    @Value("${deepseek.model}")
    private String defaultModel;

    @Value("${deepseek.apiUrl}")
    private String apiUrl;

    @Value("${deepseek.default.maxTokens:1000}")
    private Integer defaultMaxTokens;

    @Value("${deepseek.default.temperature:0.7}")
    private Double defaultTemperature;

    private final ObjectMapper objectMapper;

    public EnhancedLlmService(@Qualifier("deepSeekWebClient") WebClient deepSeekWebClient,
                              ObjectMapper objectMapper) {
        this.deepSeekWebClient = deepSeekWebClient;
        this.objectMapper = objectMapper;
    }

    /**
     * Calls DeepSeek and returns raw text in a wrapper.
     * The orchestrator is responsible for prompt, context, and post-processing.
     */
    public Mono<EnhancedLlmResponse> generateEnhancedReply(long chatId, long triggeringMessageId) {
        // The orchestrator builds the request; this method is kept for compatibility.
        return Mono.empty();
    }

    public Mono<String> callDeepSeekApi(DeepSeekChatRequest request, long chatId) {
        // Apply defaults to avoid nulls in payload
        String model = request.model() != null ? request.model() : defaultModel;
        Integer maxTokens = request.max_tokens() != null ? request.max_tokens() : defaultMaxTokens;
        Double temperature = request.temperature() != null ? request.temperature() : defaultTemperature;
        Double frequencyPenalty = request.frequency_penalty();
        Double presencePenalty = request.presence_penalty();
        Double topP = request.top_p();
        boolean stream = Boolean.TRUE.equals(request.stream());

        DeepSeekChatRequest resolvedRequest = new DeepSeekChatRequest(
                request.messages(),
                model,
                maxTokens,
                temperature,
                frequencyPenalty,
                presencePenalty,
                topP,
                stream
        );

        logDeepSeekRequest(resolvedRequest, chatId);

        return deepSeekWebClient.post()
                .uri(apiUrl)
                .bodyValue(resolvedRequest)
                .retrieve()
                .bodyToMono(DeepSeekChatResponse.class)
                .timeout(Duration.ofSeconds(30))
                .doOnNext(resp -> logDeepSeekResponse(resp, chatId))
                .mapNotNull(resp -> extractContent(resp, chatId))
                .onErrorResume(WebClientResponseException.class, error -> {
                    log.error("[Chat {}] DeepSeek API error: status={}, body={}", chatId, error.getRawStatusCode(), error.getResponseBodyAsString());
                    return Mono.empty();
                })
                .onErrorResume(e -> {
                    log.error("[Chat {}] DeepSeek API call failed: {}", chatId, e.getMessage(), e);
                    return Mono.empty();
                });
    }

    private String extractContent(DeepSeekChatResponse response, long chatId) {
        if (response == null || response.choices() == null || response.choices().isEmpty()) {
            log.warn("[Chat {}] DeepSeek response is empty", chatId);
            return null;
        }
        ResponseChoice choice = response.choices().get(0);
        return choice.message() != null ? choice.message().content() : null;
    }

    private void logDeepSeekRequest(DeepSeekChatRequest request, long chatId) {
        if (!downstreamPayloadLoggingEnabled || !log.isDebugEnabled()) {
            return;
        }
        try {
            log.debug("[Chat {}] DeepSeek request payload:\n{}", chatId,
                    objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(request));
        } catch (JsonProcessingException e) {
            log.warn("[Chat {}] Unable to serialize DeepSeek request: {}", chatId, e.getMessage());
        }
    }

    private void logDeepSeekResponse(DeepSeekChatResponse response, long chatId) {
        if (!downstreamPayloadLoggingEnabled || !log.isDebugEnabled()) {
            return;
        }
        try {
            log.debug("[Chat {}] DeepSeek response payload:\n{}", chatId,
                    objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(response));
        } catch (JsonProcessingException e) {
            log.warn("[Chat {}] Unable to serialize DeepSeek response: {}", chatId, e.getMessage());
        }
    }

    public record EnhancedLlmResponse(String formattedContent, String rawContent, ResponseStyle style,
                                      ResponseTone tone, int contextMessages, int contextCharacters,
                                      ResponseFormat format, io.github.sekator778.personastandin.domain.ResponseTemplate template) {

        public EnhancedLlmResponse withFormattedContent(String newContent) {
            return new EnhancedLlmResponse(newContent, rawContent, style, tone, contextMessages, contextCharacters, format, template);
        }
    }

    public enum ResponseFormat { TEXT, MARKDOWN, JSON, HTML }
}
