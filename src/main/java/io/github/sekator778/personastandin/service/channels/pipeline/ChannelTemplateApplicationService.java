package io.github.sekator778.personastandin.service.channels.pipeline;

import io.github.sekator778.personastandin.domain.ChatConfig;
import reactor.core.publisher.Mono;

/**
 * Phase 3: Channel Template Application Service.
 * Applies configuration templates to channels based on characteristics and strategy.
 */
public interface ChannelTemplateApplicationService {

    /**
     * Processes a single channel through Phase 3 (Template Application).
     *
     * @param config ChatConfig in LINKED phase
     * @return Mono emitting true if processing succeeded, false otherwise
     */
    Mono<Boolean> processChannel(ChatConfig config);
}
