package io.github.sekator778.personastandin.service.orchestration;

import io.github.sekator778.personastandin.domain.ResponseStyle;
import io.github.sekator778.personastandin.dto.ResponsePayload;
import io.github.sekator778.personastandin.service.llm.EnhancedLlmService;
import org.springframework.stereotype.Component;

/**
 * Maps EnhancedLlmResponse -> ResponsePayload with light post-processing.
 */
@Component
public class ResponseMapper {

    private final ResponsePostProcessor responsePostProcessor;

    public ResponseMapper(ResponsePostProcessor responsePostProcessor) {
        this.responsePostProcessor = responsePostProcessor;
    }

    public ResponsePayload mapEnhanced(EnhancedLlmService.EnhancedLlmResponse response, int ctxMessages, int ctxChars) {
        String processed = responsePostProcessor.postProcess(response.formattedContent(), response.template());
        return ResponsePayload.ofEnhanced(
                processed,
                response.style() != null ? response.style() : ResponseStyle.ADAPTIVE,
                response.tone(),
                ctxMessages,
                ctxChars,
                response.format().name()
        );
    }
}
