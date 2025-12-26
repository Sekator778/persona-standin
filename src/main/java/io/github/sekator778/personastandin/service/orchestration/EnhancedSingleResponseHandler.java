package io.github.sekator778.personastandin.service.orchestration;

import io.github.sekator778.personastandin.domain.ResponseStyle;
import io.github.sekator778.personastandin.domain.ResponseTemplate;
import io.github.sekator778.personastandin.domain.ResponseTone;
import io.github.sekator778.personastandin.domain.LlmQueryPhase;
import io.github.sekator778.personastandin.dto.ResponsePayload;
import io.github.sekator778.personastandin.service.llm.EnhancedLlmService;
import io.github.sekator778.personastandin.service.llm.dto.ApiMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@Component
public class EnhancedSingleResponseHandler {

    private static final Logger log = LoggerFactory.getLogger(EnhancedSingleResponseHandler.class);

    private final ContextCollector contextCollector;
    private final LlmMessageBuilder llmMessageBuilder;
    private final LlmCallService llmCallService;
    private final SearchAugmentor searchAugmentor;
    private final ResponsePostProcessor responsePostProcessor;
    private final ResponseMapper responseMapper;
    private final PendingResponseCoordinator pendingResponseCoordinator;
    private final LlmTrackingFacade trackingFacade;

    public EnhancedSingleResponseHandler(ContextCollector contextCollector,
                                        LlmMessageBuilder llmMessageBuilder,
                                        LlmCallService llmCallService,
                                        SearchAugmentor searchAugmentor,
                                        ResponsePostProcessor responsePostProcessor,
                                        ResponseMapper responseMapper,
                                        PendingResponseCoordinator pendingResponseCoordinator,
                                        LlmTrackingFacade trackingFacade) {
        this.contextCollector = contextCollector;
        this.llmMessageBuilder = llmMessageBuilder;
        this.llmCallService = llmCallService;
        this.searchAugmentor = searchAugmentor;
        this.responsePostProcessor = responsePostProcessor;
        this.responseMapper = responseMapper;
        this.pendingResponseCoordinator = pendingResponseCoordinator;
        this.trackingFacade = trackingFacade;
    }

    public Mono<ResponsePayload> handle(long chatId, long triggeringMessageId, String rawText, BotContextResolver.ResolvedConfig cfg) {
        ResponseTemplate template = cfg.template();
        return contextCollector.collect(chatId, triggeringMessageId)
                .flatMap(context -> trackingFacade.start(chatId, triggeringMessageId, rawText, "ENHANCED", cfg)
                        .map(Optional::of)
                        .defaultIfEmpty(Optional.empty())
                        .flatMap(tracker -> generate(chatId, triggeringMessageId, rawText, cfg, template, context, tracker.orElse(null))));
    }

    private Mono<ResponsePayload> generate(long chatId,
                                          long triggeringMessageId,
                                          String rawText,
                                          BotContextResolver.ResolvedConfig cfg,
                                          ResponseTemplate template,
                                          ContextCollector.ConversationContext context,
                                          io.github.sekator778.personastandin.service.tracking.LlmQueryTracker tracker) {
        return llmMessageBuilder.buildApiMessagesWithSystem(chatId, context, cfg, "ENHANCED")
                .flatMap(apiMessages -> callEnhanced(chatId, triggeringMessageId, rawText, cfg, template, context, apiMessages, tracker));
    }

    private Mono<ResponsePayload> callEnhanced(long chatId,
                                              long triggeringMessageId,
                                              String rawText,
                                              BotContextResolver.ResolvedConfig cfg,
                                              ResponseTemplate template,
                                              ContextCollector.ConversationContext context,
                                              List<ApiMessage> apiMessages,
                                              io.github.sekator778.personastandin.service.tracking.LlmQueryTracker tracker) {
        return llmCallService.call(chatId, triggeringMessageId, "ENHANCED", apiMessages, cfg.config(), cfg.llmParameters(),
                        tracker, LlmQueryPhase.SINGLE_STAGE_GENERATION, 1, Map.of("stage", "single"))
                .flatMap(raw -> searchAugmentor.augmentIfNeeded(raw, rawText != null ? rawText : "", chatId))
                .map(content -> {
                    String processed = responsePostProcessor.postProcess(content, template);
                    llmCallService.logNormalizedIfChanged(chatId, "ENHANCED", content, processed);
                    return responseMapper.mapEnhanced(
                            new EnhancedLlmService.EnhancedLlmResponse(
                                    processed,
                                    content,
                                    Optional.ofNullable(template).map(ResponseTemplate::getResponseStyle).orElse(ResponseStyle.ADAPTIVE),
                                    Optional.ofNullable(template).map(ResponseTemplate::getResponseTone).orElse(ResponseTone.NEUTRAL),
                                    context.totalMessages(),
                                    context.totalCharacters(),
                                    EnhancedLlmService.ResponseFormat.TEXT,
                                    template
                            ),
                            context.totalMessages(),
                            context.totalCharacters());
                })
                .doOnSubscribe(sub -> log.debug("[Chat {}] Используем расширенный пайплайн (ENHANCED)", chatId))
                .map(resp -> {
                    if (resp == null || resp.content() == null || resp.content().isBlank()) {
                        log.warn("[Chat {}] ENHANCED вернул пустой ответ, используем fallback", chatId);
                        return ResponsePayload.ofEnhanced(
                                "Извините, не могу ответить сейчас.",
                                Optional.ofNullable(template).map(ResponseTemplate::getResponseStyle).orElse(ResponseStyle.ADAPTIVE),
                                Optional.ofNullable(template).map(ResponseTemplate::getResponseTone).orElse(ResponseTone.NEUTRAL),
                                context.totalMessages(),
                                context.totalCharacters(),
                                "TEXT"
                        );
                    }
                    return resp;
                })
                .switchIfEmpty(Mono.fromCallable(() -> {
                    log.warn("[Chat {}] ENHANCED цепочка вернула empty, используем fallback", chatId);
                    return ResponsePayload.ofEnhanced(
                            "Извините, не могу ответить сейчас.",
                            Optional.ofNullable(template).map(ResponseTemplate::getResponseStyle).orElse(ResponseStyle.ADAPTIVE),
                            Optional.ofNullable(template).map(ResponseTemplate::getResponseTone).orElse(ResponseTone.NEUTRAL),
                            context.totalMessages(),
                            context.totalCharacters(),
                            "TEXT"
                    );
                }))
                .flatMap(payload -> pendingResponseCoordinator.maybeQueuePending(chatId, triggeringMessageId, cfg, payload.content(), payload.tone(), "ENHANCED")
                        .flatMap(queued -> {
                            Mono<Void> tracked = trackingFacade.markCompletedOrSkip(tracker, payload.content(), queued);
                            if (queued) {
                                return tracked.then(Mono.empty());
                            }
                            return tracked.thenReturn(payload);
                        }));
    }
}
