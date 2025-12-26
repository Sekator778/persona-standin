package io.github.sekator778.personastandin.service.orchestration;

import io.github.sekator778.personastandin.domain.ResponseStyle;
import io.github.sekator778.personastandin.domain.ResponseTemplate;
import io.github.sekator778.personastandin.service.llm.DeepSeekService;
import io.github.sekator778.personastandin.service.llm.EnhancedLlmService;
import io.github.sekator778.personastandin.service.llm.dto.DeepSeekChatRequest;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Simplified adapter to existing LLM services.
 * For now it reuses them; later it can be replaced with a direct LLM client call.
 */
@Component
public class LLMCaller {

    private final EnhancedLlmService enhancedLlmService;
    private final DeepSeekService deepSeekService;

    public LLMCaller(EnhancedLlmService enhancedLlmService,
                     DeepSeekService deepSeekService) {
        this.enhancedLlmService = enhancedLlmService;
        this.deepSeekService = deepSeekService;
    }

    public Mono<String> callEnhanced(long chatId, long triggeringMessageId, DeepSeekChatRequest request) {
        // EnhancedLlmService only calls the model. If it returns empty, fall back to DeepSeek.
        return enhancedLlmService.callDeepSeekApi(request, chatId)
                .switchIfEmpty(callLegacy(chatId, triggeringMessageId));
    }

    public Mono<String> callConcise(long chatId, long triggeringMessageId, ResponseTemplate template) {
        // Short path: call DeepSeek directly without complex context.
        return callLegacy(chatId, triggeringMessageId);
    }

    public Mono<String> callLegacy(long chatId, long triggeringMessageId) {
        return deepSeekService.generateReplyAsync(chatId, triggeringMessageId);
    }
}
