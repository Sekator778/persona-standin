package io.github.sekator778.personastandin.service;

import io.github.sekator778.personastandin.domain.ResponseIntent;
import io.github.sekator778.personastandin.dto.HumanizedResponseDto;
import io.github.sekator778.personastandin.dto.MessageContextDto;
import io.github.sekator778.personastandin.repository.MessageRepository;
import io.github.sekator778.personastandin.service.cache.SyncEnabledChatsCache;
import io.github.sekator778.personastandin.service.command.CommandService;
import io.github.sekator778.personastandin.service.orchestration.ResponseOrchestrator;
import io.github.sekator778.personastandin.service.persistence.MessagePersistenceService;
import io.github.sekator778.personastandin.telegram.TelegramClientFacade;
import it.tdlight.jni.TdApi;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.util.Random;


@Service
public class TelegramListenerService {
    private static final Logger log = LoggerFactory.getLogger(TelegramListenerService.class);
    private final TelegramClientFacade client;
    private final MessageRepository messageRepository;
    private final KafkaMessageProducerService kafkaProducerService;
    private final MessagePersistenceService messagePersistenceService;
    private final CommandService commandService;
    private final ResponseOrchestrator responseOrchestrator;
    private final Long allowedCommandChatId;
    private final SyncEnabledChatsCache syncEnabledChatsCache;

    private volatile Long botUserId = null;
    private volatile String botFirstName = null;
    private final Random random = new Random();

    public TelegramListenerService(TelegramClientFacade client,
                                   MessageRepository messageRepository,
                                   KafkaMessageProducerService kafkaProducerService,
                                   MessagePersistenceService messagePersistenceService,
                                   CommandService commandService,
                                   ResponseOrchestrator responseOrchestrator,
                                   Long allowedCommandChatId,
                                   SyncEnabledChatsCache syncEnabledChatsCache) {
        this.client = client;
        this.messageRepository = messageRepository;
        this.kafkaProducerService = kafkaProducerService;
        this.messagePersistenceService = messagePersistenceService;
        this.commandService = commandService;
        this.responseOrchestrator = responseOrchestrator;
        this.allowedCommandChatId = allowedCommandChatId;
        this.syncEnabledChatsCache = syncEnabledChatsCache;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void initializeBotInfo() {
        log.info("Fetching bot's own user information and registering handlers...");

        try {
            client.addUpdateHandler(TdApi.UpdateNewMessage.class, this::handleNewMessage);
            client.addUpdateHandler(TdApi.UpdateMessageSendSucceeded.class, this::handleMessageSendSucceeded);
            log.info("=== All update handlers RE-REGISTERED on ApplicationReady ===");
        } catch (Exception e) {
            log.error("Failed to re-register update handlers: {}", e.getMessage());
        }

        Mono.<TdApi.User>create(sink ->
                client.send(new TdApi.GetMe(), result -> {
                    if (result.isError()) {
                        sink.error(new RuntimeException("Failed to get bot info: " + result.getError().message));
                    } else {
                        sink.success(result.get());
                    }
                })
        ).subscribe(
                me -> {
                    this.botUserId = me.id;
                    this.botFirstName = me.firstName;
                    log.info("Successfully fetched bot info. UserID: {}, FirstName: {}", this.botUserId, this.botFirstName);
                    if (me.usernames == null || me.usernames.activeUsernames == null || me.usernames.activeUsernames.length == 0) {
                        log.warn("Bot does not have an active username set in Telegram.");
                    } else {
                        log.info("Bot username (@{}) is available.", me.usernames.activeUsernames[0]);
                    }
                },
                error -> log.error("!!! FAILED to get bot's own info (GetMe): {}", error.getMessage(), error)
        );
    }

    @PostConstruct
    public void registerListener() {
        log.info("TelegramListenerService PostConstruct - handler registration will happen on ApplicationReady");
    }

    private void handleNewMessage(TdApi.Update update) {
        TdApi.Message newMsg = ((TdApi.UpdateNewMessage) update).message;
        long chatId = newMsg.chatId;
        long msgId = newMsg.id;

        log.info("=== MESSAGE RECEIVED === Chat: {}, MsgId: {}, Outgoing: {}", chatId, msgId, newMsg.isOutgoing);

        if (newMsg.isOutgoing) {
            log.debug("Ignoring outgoing (bot) message {} in listener. It will be persisted by the sender.", msgId);
            return;
        }

        syncEnabledChatsCache.getConfig(chatId)
                .switchIfEmpty(Mono.defer(() -> {
                    log.debug("[Chat {}] No chat configuration found, skipping message {}", chatId, msgId);
                    return Mono.empty();
                }))
                .flatMap(config -> {
                    boolean allowTracking = config.isEnabled()
                            || config.isSyncEnabled()
                            || config.getPrimaryChannelId() != null;
                    if (!allowTracking) {
                        log.debug("[Chat {}] Chat disabled for both responses and sync, skipping message {}", chatId, msgId);
                        return Mono.empty();
                    }

                    Mono<TdApi.Message> deduplicated = isDuplicateMessage(chatId, msgId, newMsg)
                            .flatMap(isDuplicate -> {
                                if (isDuplicate) {
                                    log.debug("Skipping duplicate/old message {}", msgId);
                                    return Mono.empty();
                                }
                                return Mono.just(newMsg);
                            });

                    if (config.isEnabled()) {
                        return deduplicated
                                .flatMap(this::processCommandsOrContinue)
                                .flatMap(this::persistAndSendToKafka);
                    }

                    // Discussion chats with primary_channel_id should still persist messages even when disabled
                    log.trace("[Chat {}] Chat disabled for responses but tracked due to sync/primary link, persisting only", chatId);
                    return deduplicated.flatMap(this::persistAndSendToKafka);
                })
                .subscribe(
                        v -> log.trace("Message processing chain completed for msgId: {}", msgId),
                        err -> log.error("Error in message processing chain for msgId: {}", msgId, err)
                );
    }

    private Mono<TdApi.Message> processCommandsOrContinue(TdApi.Message msg) {
        if (msg.content instanceof TdApi.MessageText textContent) {
            String text = textContent.text.text;
            if (text != null && text.startsWith("/")) {
                log.info("[Chat {}] Detected command: {}", msg.chatId, text);
                Long senderId = (msg.senderId instanceof TdApi.MessageSenderUser userSender) ? userSender.userId : null;

                return commandService.processCommand(msg.chatId, msg.id, senderId, text)
                        .flatMap(responseOpt -> {
                            if (responseOpt.isPresent()) {
                                return humanizeCommandResponse(responseOpt.get(), senderId, msg.chatId, text)
                                        .flatMap(humanizedResponse ->
                                                applyTypingDelayAndSend(msg.chatId, msg.id, humanizedResponse, senderId)
                                        )
                                        .then(Mono.empty());
                            } else {
                                log.debug("[Chat {}] Command '{}' returned empty response. Stopping.", msg.chatId, text);
                                return Mono.empty();
                            }
                        });
            }
        }
        return Mono.just(msg);
    }

    private Mono<Void> persistAndSendToKafka(TdApi.Message msg) {
        // Using original TDLib chat ID directly
        long chatId = msg.chatId;
        long messageId = msg.id;

        return syncEnabledChatsCache.syncEnabled(chatId)
                .onErrorResume(error -> {
                    log.warn("[Chat {}] Failed to resolve sync-enabled flag for message {}. Proceeding as enabled. Reason: {}", chatId, messageId, error.getMessage());
                    return Mono.just(true);
                })
                .flatMap(syncEnabled -> {
                    if (!syncEnabled) {
                        log.debug("[Chat {}] Sync disabled via cache, skipping message {}", chatId, messageId);
                        return Mono.empty();
                    }

                    return messagePersistenceService.persistMessage(chatId, msg)
                            .doOnSuccess(p -> log.debug("[Chat {}] Message {} persisted successfully", chatId, messageId))
                            .doOnError(e -> log.error("[Chat {}] Failed to persist message {}: {}", chatId, messageId, e.getMessage(), e))
                            .flatMap(persistedEntity -> {
                                log.debug("[Chat {}] Sending message {} to Kafka after successful DB persist", chatId, messageId);
                                return sendToKafkaReactive(chatId, messageId);
                            })
                            .switchIfEmpty(Mono.defer(() -> {
                                log.debug("[Chat {}] Message {} not persisted (sync disabled or filtered), skipping Kafka send", chatId, messageId);
                                return Mono.empty();
                            }));
                });
    }

    private void handleMessageSendSucceeded(TdApi.UpdateMessageSendSucceeded update) {
        if (update == null || update.message == null) {
            log.warn("Received UpdateMessageSendSucceeded without message payload");
            return;
        }
        // Using original TDLib chat ID directly
        long chatId = update.message.chatId;
        long provisionalId = update.oldMessageId;

        messagePersistenceService.updateMessageAfterSend(chatId, provisionalId, update.message)
                .doOnSuccess(v -> log.debug("[Chat {}] Message send succeeded: provisionalId={} -> finalId={}", chatId, provisionalId, update.message.id))
                .doOnError(e -> log.error("[Chat {}] Failed to update provisional message {} after send succeeded: {}", chatId, provisionalId, e.getMessage(), e))
                .subscribe();
    }

    private Mono<Void> sendToKafkaReactive(long chatId, long msgId) {
        return kafkaProducerService.sendNewMessageNotification(chatId, msgId)
                .doOnSubscribe(sub -> log.info("=== KAFKA SEND STARTED === Chat: {}, MsgId: {}", chatId, msgId))
                .doOnSuccess(result -> log.info("[Chat {}] Message {} sent to Kafka for human-like processing ✅", chatId, msgId))
                .doOnError(e -> log.error("[Chat {}] Failed to send message {} to Kafka: {}", chatId, msgId, e.getMessage(), e))
                .subscribeOn(Schedulers.boundedElastic())
                .retryWhen(reactor.util.retry.Retry.backoff(2, Duration.ofSeconds(1))
                        .doBeforeRetry(retrySignal -> log.warn("[Chat {}] Retrying Kafka send for message {}. Attempt: {}", chatId, msgId, retrySignal.totalRetries() + 1)))
                .then();
    }

    private Mono<Void> sendDirectTelegramResponse(long chatId, long replyToMessageId, String text) {
        return Mono.create(sink -> {
            TdApi.InputMessageContent content = new TdApi.InputMessageText(new TdApi.FormattedText(text, null), null, false);
            TdApi.InputMessageReplyToMessage replyTo = new TdApi.InputMessageReplyToMessage();
            replyTo.chatId = chatId;
            replyTo.messageId = replyToMessageId;
            TdApi.SendMessage request = new TdApi.SendMessage(chatId, 0, replyTo, null, null, content);

            log.debug("[Chat {}] Sending direct response to message {}", chatId, replyToMessageId);
            client.send(request, result -> {
                if (result.isError()) {
                    log.error("[Chat {}] Failed to send direct response to message {}: {}", chatId, replyToMessageId, result.getError());
                    sink.error(new RuntimeException("Failed to send message: " + result.getError().message));
                } else {
                    log.info("[Chat {}] Successfully sent direct response to message {}. New message id: {}", chatId, replyToMessageId, result.get().id);
                    sink.success();
                }
            });
        });
    }

    private Mono<Void> applyTypingDelayAndSend(long chatId, long msgId, String response, Long userId) {
        log.debug("[Chat {}] Sending command response immediately (typing indicator disabled)", chatId);
        return sendDirectTelegramResponse(chatId, msgId, response);
    }

    private Mono<Boolean> isDuplicateMessage(long chatId, long msgId, TdApi.Message message) {
        return messageRepository.findByChatIdAndMessageId(chatId, msgId)
                .map(existing -> {
                    log.debug("[Chat {}] Message {} already exists in database - confirmed duplicate", chatId, msgId);
                    return true;
                })
                .switchIfEmpty(Mono.defer(() -> {
                    if (isServiceMessage(message)) {
                        log.debug("[Chat {}] Service message {} detected - allowing processing", chatId, msgId);
                        return Mono.just(false);
                    }
                    return Mono.just(false);
                }));
    }

    private Mono<String> humanizeCommandResponse(String originalResponse, Long senderId, long chatId, String userCommand) {
        try {
            if (isTechnicalCommand(userCommand)) {
                log.debug("[Chat {}] Technical command detected, returning unmodified response", chatId);
                return Mono.just(originalResponse);
            }
            if (senderId == null) {
                return Mono.just(addBasicHumanization(originalResponse));
            }

            MessageContextDto context = MessageContextDto.basic(chatId, userCommand);
            ResponseIntent intent = determineCommandIntent(userCommand);

            return Mono.just(originalResponse);

        } catch (Exception e) {
            log.warn("[Chat {}] Synchronous error before humanization, using original: {}", chatId, e.getMessage());
            return Mono.just(originalResponse);
        }
    }

    private boolean isTechnicalCommand(String commandText) {
        String lowerCommand = commandText.toLowerCase();
        return lowerCommand.startsWith("/set_prompt") ||
                lowerCommand.startsWith("/set_limit") ||
                lowerCommand.startsWith("/set_name") ||
                lowerCommand.startsWith("/set_title") ||
                lowerCommand.startsWith("/set_style") ||
                lowerCommand.startsWith("/set_length") ||
                lowerCommand.startsWith("/set_language") ||
                lowerCommand.startsWith("/set_traits") ||
                lowerCommand.startsWith("/set_context") ||
                lowerCommand.startsWith("/get_config") ||
                lowerCommand.startsWith("/enable_config") ||
                lowerCommand.startsWith("/disable_config") ||
                lowerCommand.startsWith("/sync_config") ||
                lowerCommand.startsWith("/sync_history") ||
                lowerCommand.startsWith("/sync_status") ||
                lowerCommand.startsWith("/sync_list") ||
                lowerCommand.startsWith("/sync_cancel") ||
                lowerCommand.startsWith("/sync_count") ||
                lowerCommand.startsWith("/delete_my_messages") ||
                lowerCommand.startsWith("/list_channels") ||
                lowerCommand.startsWith("/list_channel") ||
                lowerCommand.startsWith("/my_profile") ||
                lowerCommand.startsWith("/toggle_ai");
    }

    private ResponseIntent determineCommandIntent(String commandText) {
        String lowerCommand = commandText.toLowerCase();
        if (lowerCommand.startsWith("/help") || lowerCommand.startsWith("/start")) {
            return ResponseIntent.INFORMATION;
        } else if (lowerCommand.startsWith("/sync")) {
            return ResponseIntent.ACKNOWLEDGMENT;
        } else if (lowerCommand.startsWith("/enable") || lowerCommand.startsWith("/disable")) {
            return ResponseIntent.ACKNOWLEDGMENT;
        } else if (lowerCommand.startsWith("/set")) {
            return ResponseIntent.ACKNOWLEDGMENT;
        } else if (lowerCommand.startsWith("/get") || lowerCommand.startsWith("/list")) {
            return ResponseIntent.INFORMATION;
        } else {
            return ResponseIntent.GENERAL;
        }
    }

    private String addBasicHumanization(String response) {
        return response.replace("Конфігурація", "Налаштування")
                .replace("успішно", "готово")
                .replace(".", random.nextDouble() < 0.3 ? ")" : ".");
    }

    private boolean isServiceMessage(TdApi.Message message) {
        return message.content instanceof TdApi.MessageChatAddMembers ||
                message.content instanceof TdApi.MessageChatDeleteMember ||
                message.content instanceof TdApi.MessageChatChangeTitle ||
                message.content instanceof TdApi.MessageChatChangePhoto ||
                message.content instanceof TdApi.MessageChatDeletePhoto ||
                message.content instanceof TdApi.MessageBasicGroupChatCreate ||
                message.content instanceof TdApi.MessageSupergroupChatCreate ||
                message.content instanceof TdApi.MessageChatUpgradeFrom ||
                message.content instanceof TdApi.MessageChatUpgradeTo ||
                message.content instanceof TdApi.MessagePinMessage ||
                message.content instanceof TdApi.MessageChatSetMessageAutoDeleteTime ||
                message.content instanceof TdApi.MessageContactRegistered ||
                message.content instanceof TdApi.MessageChatJoinByLink ||
                message.content instanceof TdApi.MessageChatJoinByRequest ||
                message.content instanceof TdApi.MessageBotWriteAccessAllowed ||
                message.content instanceof TdApi.MessageCustomServiceAction ||
                message.content instanceof TdApi.MessageForumTopicCreated ||
                message.content instanceof TdApi.MessageForumTopicEdited ||
                message.content instanceof TdApi.MessageForumTopicIsClosedToggled ||
                message.content instanceof TdApi.MessageForumTopicIsHiddenToggled ||
                message.content instanceof TdApi.MessageCall ||
                message.content instanceof TdApi.MessageGameScore;
    }
}
