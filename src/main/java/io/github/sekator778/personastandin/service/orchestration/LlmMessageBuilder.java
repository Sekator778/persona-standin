package io.github.sekator778.personastandin.service.orchestration;

import io.github.sekator778.personastandin.domain.PendingResponse;
import io.github.sekator778.personastandin.domain.User;
import io.github.sekator778.personastandin.service.UserService;
import io.github.sekator778.personastandin.service.llm.conversation.LlmConversationFormatter;
import io.github.sekator778.personastandin.service.llm.conversation.LlmSpeakerContext;
import io.github.sekator778.personastandin.service.llm.dto.ApiMessage;
import io.github.sekator778.personastandin.service.telegram.TelegramSelfUserIdResolver;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.util.LinkedList;
import java.util.List;
import java.util.Optional;

@Component
public class LlmMessageBuilder {

    private final PromptBuilder promptBuilder;
    private final TelegramSelfUserIdResolver selfUserIdResolver;
    private final PendingResponseCoordinator pendingResponseCoordinator;
    private final UserService userService;

    public LlmMessageBuilder(PromptBuilder promptBuilder,
                             TelegramSelfUserIdResolver selfUserIdResolver,
                             PendingResponseCoordinator pendingResponseCoordinator,
                             UserService userService) {
        this.promptBuilder = promptBuilder;
        this.selfUserIdResolver = selfUserIdResolver;
        this.pendingResponseCoordinator = pendingResponseCoordinator;
        this.userService = userService;
    }

    public Mono<List<ApiMessage>> buildApiMessagesWithSystem(long chatId,
                                                             ContextCollector.ConversationContext context,
                                                             BotContextResolver.ResolvedConfig cfg,
                                                             String pipelineLabel) {
        String botInstanceId = cfg != null ? cfg.botInstanceId() : null;
        Mono<Long> selfUserIdMono = selfUserIdResolver.resolveSelfUserId(botInstanceId).defaultIfEmpty(0L);

        Mono<List<PendingResponse>> pendingMono = pendingResponseCoordinator.loadPendingContext(chatId,
                context != null && context.triggeringMessage() != null ? context.triggeringMessage().getMessageId() : null,
                botInstanceId);

        LlmConversationFormatter.FormatResult fallback = LlmConversationFormatter.format(
                context.contextMessages(),
                context.triggeringMessage(),
                botInstanceId,
                null
        );

        Mono<LlmConversationFormatter.FormatResult> conversationMono = selfUserIdMono
                .map(selfUserId -> selfUserId != null && selfUserId != 0L
                        ? LlmConversationFormatter.format(
                        context.contextMessages(),
                        context.triggeringMessage(),
                        botInstanceId,
                        selfUserId
                )
                        : fallback)
                .onErrorReturn(fallback);

        Mono<Optional<User>> userMono = resolveUserForPrompt(context)
                .map(Optional::ofNullable)
                .switchIfEmpty(Mono.just(Optional.empty()));

        return Mono.zip(userMono, conversationMono, pendingMono)
                .map(tuple -> {
                    User user = tuple.getT1().orElse(null);
                    LlmConversationFormatter.FormatResult conversation = tuple.getT2();
                    List<PendingResponse> pending = tuple.getT3();
                    LinkedList<ApiMessage> finalMessages = new LinkedList<>(conversation.messages());
                    LlmSpeakerContext speakers = conversation.speakerContext();
                    finalMessages.addFirst(new ApiMessage(
                            "system",
                            promptBuilder.buildEnhancedPrompt(
                                    cfg.template(),
                                    cfg.config(),
                                    cfg.rateLimits(),
                                    cfg.llmParameters(),
                                    "Respond naturally with context.",
                                    cfg.config() != null ? cfg.config().getLanguage() : "auto",
                                    user,
                                    speakers,
                                    pending
                            )));
                    return finalMessages;
                });
    }

    private Mono<User> resolveUserForPrompt(ContextCollector.ConversationContext context) {
        if (context == null) {
            return Mono.empty();
        }
        var triggering = context.triggeringMessage();
        if (triggering == null || triggering.getSenderId() == null) {
            return Mono.empty();
        }
        return userService.getUserByTelegramId(triggering.getSenderId())
                .onErrorResume(e -> Mono.empty());
    }
}
