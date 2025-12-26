package io.github.sekator778.personastandin.service.decision;

import io.github.sekator778.personastandin.domain.*;
import io.github.sekator778.personastandin.repository.*;
import io.github.sekator778.personastandin.service.decision.ConversationAnalysisService.ConversationContext;
import io.github.sekator778.personastandin.service.decision.ConversationAnalysisService.TopicComplexity;
import io.github.sekator778.personastandin.service.processing.MessageRateLimiterService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Decides whether to respond to a message.
 * Uses trigger settings from the DB (TriggerCondition) to determine WHEN to respond.
 */
@Service
public final class ResponseDecisionEngine {

    private static final Logger log = LoggerFactory.getLogger(ResponseDecisionEngine.class);
    private static final Duration BOT_SUSPICION_WINDOW = Duration.ofHours(2);
    private static final Duration REPOSITORY_TIMEOUT = Duration.ofSeconds(5);
    private static final String[] DIRECT_BOT_PHRASES = {
            "ты бот",
            "вы бот",
            "этот бот",
            "эта бот",
            "этого бота",
            "бот галим",
            "бот туп",
            "бот иди",
            "бот вон",
            "бот выключ",
            "бот забан",
            "бот бан",
            "бот уход",
            "бот свал",
            "бот исчез",
            "бот вали",
            "бот пропад",
            "бот убер",
            "бот пошол"
    };
    private static final Pattern FORCEFUL_BOT_COMMAND_PATTERN =
            Pattern.compile("бот[а-яa-z0-9\\s\\-]{0,12}(пош[еёо]л|пошла|иди|уйди|вали|свали|уходи|пропади|исчезни|убери|уберите|забань|забаньте|баньте|удали|удалите)");
    private static final Pattern FORCEFUL_COMMAND_BEFORE_BOT_PATTERN =
            Pattern.compile("(пош[еёо]л|пошла|иди|уйди|вали|свали|уходи|пропади|исчезни|убери|уберите|забань|забаньте|баньте|удали|удалите)[а-яa-z0-9\\s\\-]{0,12}бот");

    private final Random random = new Random();
    private final ChatConfigRepository chatConfigRepository;
    private final RateLimitsRepository rateLimitsRepository;
    private final TopicRestrictionRepository topicRestrictionRepository;
    private final TriggerConditionRepository triggerConditionRepository;
    private final MessageRateLimiterService rateLimiterService;
    private final MessageRepository messageRepository;
    private final CooldownService cooldownService;

    public ResponseDecisionEngine(ChatConfigRepository chatConfigRepository,
                                  RateLimitsRepository rateLimitsRepository,
                                  TopicRestrictionRepository topicRestrictionRepository,
                                  TriggerConditionRepository triggerConditionRepository,
                                  MessageRateLimiterService rateLimiterService,
                                  MessageRepository messageRepository,
                                  CooldownService cooldownService) {
        this.chatConfigRepository = chatConfigRepository;
        this.rateLimitsRepository = rateLimitsRepository;
        this.topicRestrictionRepository = topicRestrictionRepository;
        this.triggerConditionRepository = triggerConditionRepository;
        this.rateLimiterService = rateLimiterService;
        this.messageRepository = messageRepository;
        this.cooldownService = cooldownService;
    }

    private enum SourceType {
        NOT_RELEVANT,
        FORWARD_FROM_PRIMARY,
        REPLY_TO_BOT
    }

    private enum UserMood {
        NEUTRAL, AGGRESSIVE, NEGATIVE
    }

    public Mono<ResponseDecision> decide(ConversationContext context) {
        if (!context.isValid()) {
            log.warn("🚫 РЕШЕНИЕ: контекст невалидный - НЕ ОТВЕЧАЕМ");
            return Mono.just(ResponseDecision.skip("Невалидный контекст"));
        }

        if (isSelfMalfunctionDetected(context)) {
            log.warn("!!! ОБНАРУЖЕН СОБСТВЕННЫЙ СБОЙ. Обработка прекращена. Summary: {}", context.topic().summary());
            return Mono.just(ResponseDecision.skip("Self-malfunction detected"));
        }

        long chatId = context.triggeringMessage().getChatId();

        if (cooldownService.isCooldownActive(chatId) != null) {
            log.info("🚫 РЕШЕНИЕ: в чате {} активен режим тишины после негатива", chatId);
            return Mono.just(ResponseDecision.skip("Активен режим тишины"));
        }

        return chatConfigRepository.findByChannelChatId(chatId)
                .flatMap(chatConfig -> {
                    if (!chatConfig.isEnabled()) {
                        log.info("🚫 РЕШЕНИЕ: чат {} отключен в конфигурации", chatId);
                        return Mono.just(ResponseDecision.skip("Чат отключен"));
                    }
                    log.debug("📋 КОНФИГУРАЦИЯ: чат {} настроен и включен", chatId);

                    MessageEntity triggeringMessage = context.triggeringMessage();

                    // FIXED: resolve sourceType asynchronously first.
                    return checkMessageSource(chatConfig, triggeringMessage)
                            .flatMap(sourceType -> {
                                // sourceType is now a regular enum we can work with.
                                UserMood mood = determineMood(triggeringMessage.getContent());

                                if (sourceType == SourceType.REPLY_TO_BOT && mood == UserMood.AGGRESSIVE) {
                                    log.warn("😡 ОБНАРУЖЕНА АГРЕССИЯ в ответе боту в чате {}. Активируем режим тишины.", chatId);
                                    cooldownService.activateCooldown(chatId);
                                    return Mono.just(ResponseDecision.skip("Обнаружена агрессия в адрес бота"));
                                }

                                return shouldActivateCooldownDueToBotDetection(context, sourceType, mood)
                                        .flatMap(shouldActivate -> {
                                            if (shouldActivate) {
                                                log.warn("😡 ОБНАРУЖЕНО УПОМИНАНИЕ БОТА с негативом в чате {}. Активируем режим тишины.", chatId);
                                                cooldownService.activateCooldown(chatId);
                                                return Mono.just(ResponseDecision.skip("Обнаружено подозрение на бота"));
                                            }

                                            if (sourceType == SourceType.FORWARD_FROM_PRIMARY || sourceType == SourceType.REPLY_TO_BOT) {
                                                log.info("✅ РЕШЕНИЕ: Прямое срабатывание по источнику '{}'.", sourceType);
                                                return respondWithRateLimits(context, chatConfig);
                                            }

                                            if (chatConfig.getPrimaryChannelId() != null) {
                                                log.info("🚫 РЕШЕНИЕ: сообщение {} в чате {} не является форвардом или ответом боту.", triggeringMessage.getMessageId(), chatId);
                                                return Mono.just(ResponseDecision.skip("Источник не релевантен для кросс-канальной логики"));
                                            }

                                            return evaluateTriggers(chatId, triggeringMessage.getContent(), context)
                                                    .flatMap(triggerResult -> {
                                                        if (!triggerResult.triggered()) {
                                                            log.info("🚫 РЕШЕНИЕ: триггеры не сработали для чата {} - {}", chatId, triggerResult.reason());
                                                            return Mono.just(ResponseDecision.skip(triggerResult.reason()));
                                                        }
                                                        log.info("✅ ТРИГГЕР СРАБОТАЛ: '{}' для чата {} (приоритет={})",
                                                                triggerResult.triggerName(), chatId, triggerResult.priority());

                                                        return isTopicRestricted(chatId, triggeringMessage.getContent())
                                                                .flatMap(isRestricted -> {
                                                                    if (isRestricted) {
                                                                        log.info("🚫 РЕШЕНИЕ: сообщение заблокировано ограничениями по темам для чата {}", chatId);
                                                                        return Mono.just(ResponseDecision.skip("Тема ограничена"));
                                                                    }
                                                                    return respondWithRateLimits(chatId, context, chatConfig, triggerResult);
                                                                });
                                                    });
                                        });
                            });
                })
                .switchIfEmpty(Mono.fromSupplier(() -> {
                    log.info("🚫 РЕШЕНИЕ: чат {} не настроен", chatId);
                    return ResponseDecision.skip("Чат не настроен");
                }));
    }

    private boolean isSelfMalfunctionDetected(ConversationContext context) {
        if (context == null || context.topic() == null || context.topic().summary() == null) {
            return false;
        }
        String summary = context.topic().summary().toLowerCase();
        // Keywords that indicate self-diagnosis of a malfunction.
        return summary.contains("сбой в работе") ||
                summary.contains("технический сбой") ||
                summary.contains("повторяет") && summary.contains("сообщения");
    }

    private Mono<ResponseDecision> respondWithRateLimits(long chatId, ConversationContext context, ChatConfig chatConfig, TriggerEvaluationResult triggerResult) {
        // checkRateLimits must be async.
        return checkRateLimits(chatId)
	                .flatMap(rateLimitResult -> {
	                    if (!rateLimitResult.allowed()) {
	                        log.info("🚫 РЕШЕНИЕ: сообщение заблокировано rate limits: {}", rateLimitResult.reason());
	                        return Mono.just(ResponseDecision.skip("Rate limit: " + rateLimitResult.reason()));
	                    }

                    incrementRateLimitCounters(chatId); // Synchronous fire-and-forget

	                    ResponseIntent intent = determineResponseIntent(context);
	                    ResponseTone tone = determineResponseTone(context);
                    ResponseLength responseLength = triggerResult.responseLength();
                    int delaySeconds = triggerResult.delaySeconds();

                    log.info("✅ РЕШЕНИЕ: ОТВЕЧАЕМ с задержкой {} сек (триггер='{}', намерение={}, тон={}, длина={})",
                            delaySeconds, triggerResult.triggerName(), intent, tone, responseLength);

                    return Mono.just(ResponseDecision.respond(1.0, intent, tone, responseLength, delaySeconds));
                });
    }


    private Mono<ResponseDecision> respondWithRateLimits(ConversationContext context, ChatConfig chatConfig) {
        long chatId = context.triggeringMessage().getChatId();

        // Fetch triggers asynchronously.
        return triggerConditionRepository
                .findByChatConfigChannelChatIdAndActiveOrderByPriorityDesc(chatId, true)
                .collectList()
                .flatMap(conditions -> {
                    TriggerCondition defaultTrigger = conditions.stream().findFirst().orElse(null);

                    int delaySeconds = defaultTrigger != null && defaultTrigger.getTimeDelaySeconds() != null ? defaultTrigger.getTimeDelaySeconds() : 5;
                    ResponseLength length = defaultTrigger != null ? defaultTrigger.getResponseLength() : ResponseLength.SHORT;
                    String triggerName = defaultTrigger != null ? defaultTrigger.getConditionName() : "direct_source";

                    TriggerEvaluationResult pseudoResult = TriggerEvaluationResult.triggered(triggerName, 99, length, delaySeconds);

                    // Call the async version of respondWithRateLimits.
                    return respondWithRateLimits(chatId, context, chatConfig, pseudoResult);
                });
    }

    private Mono<SourceType> checkMessageSource(ChatConfig chatConfig, MessageEntity message) {
        if (message == null || message.isOutgoing()) {
            return Mono.just(SourceType.NOT_RELEVANT);
        }

        Long primaryChannelId = chatConfig.getPrimaryChannelId();

        // isReplyToBotMessage is async now.
        return isReplyToBotMessage(chatConfig, message)
                .map(isReply -> {
                    if (isReply) {
                        // Do not reply to comments in the primary channel.
                        if (primaryChannelId != null && primaryChannelId.equals(message.getChatId())) {
                            log.info("🔎 SOURCE CHECK: {} — комментарий в основном канале {}, игнорируем",
                                    message.getMessageId(), primaryChannelId);
                            return SourceType.NOT_RELEVANT;
                        }

                        log.info("🔎 SOURCE CHECK: {} — классифицировано как ответ на сообщение бота в чате обсуждений",
                                message.getMessageId());
                        return SourceType.REPLY_TO_BOT;
                    }

                    if (primaryChannelId != null) {
                        Long forwardFrom = message.getForwardFromChatId();
                        Long senderId = message.getSenderId();
                        if (primaryChannelId.equals(forwardFrom) || primaryChannelId.equals(senderId)) {
                            log.info("🔎 SOURCE CHECK: {} — классифицировано как форвард из основного канала {}", message.getMessageId(), primaryChannelId);
                            return SourceType.FORWARD_FROM_PRIMARY;
                        }
                    }

                    return SourceType.NOT_RELEVANT;
                });
    }

    private UserMood determineMood(String content) {
        if (content == null || content.isBlank()) {
            return UserMood.NEUTRAL;
        }
        String lower = content.toLowerCase();

        String[] aggressiveWords = {
                "тупой", "бот", "забаньте", "удали", "галимый", "ботяра", "пошел вон",
                "админ", "забань", "удалите" // Add new words
        };
        for (String word : aggressiveWords) {
            // Look for words that may be part of a call to admin.
            if (lower.contains("админ") && (lower.contains("удал") || lower.contains("забан"))) {
                return UserMood.AGGRESSIVE;
            }
            // Standard whole-word check.
            if (Pattern.compile("\\b" + Pattern.quote(word) + "\\b").matcher(lower).find()) {
                return UserMood.AGGRESSIVE;
            }
        }

        String[] negativeWords = {"бред", "чушь", "не согласен", "плохо", "ужас"};
        for (String word : negativeWords) {
            if (Pattern.compile("\\b" + Pattern.quote(word) + "\\b").matcher(lower).find()) {
                return UserMood.NEGATIVE;
            }
        }
        return UserMood.NEUTRAL;
    }

    /**
     * Determines whether to activate cooldown due to a suspicious bot mention.
     */
    private Mono<Boolean> shouldActivateCooldownDueToBotDetection(ConversationContext context,
                                                                  SourceType sourceType,
                                                                  UserMood mood) {
        boolean isIndirectSource = sourceType == SourceType.NOT_RELEVANT || sourceType == SourceType.FORWARD_FROM_PRIMARY;
        if (!isIndirectSource || mood != UserMood.AGGRESSIVE) {
            return Mono.just(false); // Synchronous check
        }

        MessageEntity trigger = context.triggeringMessage();
        if (trigger == null) {
            return Mono.just(false);
        }
        String content = trigger.getContent();
        if (content == null || content.isBlank() || !containsBotKeyword(content)) {
            return Mono.just(false);
        }

        // Start async path.
        return findLastBotMessageBeforeTrigger(context)
                .map(lastBotMessage -> {
                    // Case 1: last bot message FOUND.
                    if (trigger.getDate() == null || lastBotMessage.getDate() == null) {
                        return true; // Cannot compare dates, err on the safe side
                    }

                    Duration sinceLastBotMessage = Duration.between(lastBotMessage.getDate(), trigger.getDate());
                    if (sinceLastBotMessage.isNegative()) {
                        return false; // Trigger is earlier than last bot message; ignore
                    }
                    // If the last bot reply is within the suspicion window, activate.
                    return sinceLastBotMessage.compareTo(BOT_SUSPICION_WINDOW) <= 0;
                })
                // Case 2: last bot message NOT FOUND (Mono empty).
                .defaultIfEmpty(containsDirectAccusation(content));
    }

    private Mono<MessageEntity> findLastBotMessageBeforeTrigger(ConversationContext context) {
        MessageEntity trigger = context.triggeringMessage();
        if (trigger == null) {
            return Mono.empty();
        }

        // First search in already loaded context (synchronous).
        Optional<MessageEntity> lastFromContext = context.recentMessages().stream()
                .filter(MessageEntity::isOutgoing)
                .filter(msg -> msg.getDate() != null && trigger.getDate() != null && !msg.getDate().isAfter(trigger.getDate()))
                .reduce((first, second) -> second);

        if (lastFromContext.isPresent()) {
            return Mono.just(lastFromContext.get());
        }

        // If not found in context, query the DB asynchronously.
        return messageRepository
                .findTopByChatIdAndIsOutgoingTrueOrderByDateDesc(trigger.getChatId())
                .filter(latestBot -> {
                    // Ensure the found message is before the trigger.
                    if (latestBot.getDate() == null || trigger.getDate() == null) {
                        return false; // Cannot compare dates
                    }
                    return !latestBot.getDate().isAfter(trigger.getDate());
                });
    }

    private boolean containsBotKeyword(String content) {
        String[] tokens = content.toLowerCase(Locale.ROOT).split("\\PL+");
        for (String token : tokens) {
            if (token.isEmpty()) {
                continue;
            }
            if ("bot".equals(token) || token.startsWith("бот")) {
                return true;
            }
        }
        return false;
    }

    private boolean containsDirectAccusation(String content) {
        String lower = content.toLowerCase(Locale.ROOT);
        for (String phrase : DIRECT_BOT_PHRASES) {
            if (lower.contains(phrase)) {
                return true;
            }
        }
        return FORCEFUL_BOT_COMMAND_PATTERN.matcher(lower).find()
                || FORCEFUL_COMMAND_BEFORE_BOT_PATTERN.matcher(lower).find();
    }

    private Mono<Boolean> isTopicRestricted(long chatId, String messageText) {
        if (messageText == null || messageText.isBlank()) {
            return Mono.just(false);
        }
        return topicRestrictionRepository.findByChatConfigChannelChatIdAndActive(chatId, true)
                .collectList()
                .map(restrictions -> {
                    if (restrictions.isEmpty()) {
                        return false;
                    }
                    String lowerMessageText = messageText.toLowerCase(Locale.ROOT);
                    for (TopicRestriction restriction : restrictions) {
                        if (restriction.getRestrictedKeywords() != null) {
                            for (String keyword : restriction.getRestrictedKeywords()) {
                                String trimmedKeyword = keyword.trim().toLowerCase(Locale.ROOT);
                                if (!trimmedKeyword.isEmpty() && lowerMessageText.contains(trimmedKeyword)) {
                                    log.debug("Сообщение заблокировано ограничением '{}' (ключевое слово: '{}')", restriction.getRestrictionName(), trimmedKeyword);
                                    return true;
                                }
                            }
                        }
                    }
                    return false;
                });
    }

    private Mono<Boolean> isReplyToBotMessage(ChatConfig chatConfig, MessageEntity message) {
        if (message.getReplyToMessageId() == null) {
            return Mono.just(false);
        }

        // Ignore comments on posts from another chat (for example, channel post comments).
        // If reply_to_chat_id != chat_id, this is a comment on a primary channel post.
        if (message.getReplyToChatId() != null && !message.getReplyToChatId().equals(message.getChatId())) {
            log.info("🔎 SOURCE CHECK: {} — комментарий к посту из другого чата (reply_to_chat_id={}, chat_id={}), игнорируем",
                    message.getMessageId(), message.getReplyToChatId(), message.getChatId());
            return Mono.just(false);
        }

        // CRITICAL: do NOT reply to comments on forwards from the primary channel.
        // Respond ONLY to direct replies to bot messages.
        return resolveReplyTarget(message)
                .flatMap(replied -> {
                    // Check: is this a reply to our bot?
                    if (replied.isOutgoing()) {
                        log.info("🔎 SOURCE CHECK: {} — reply к СОБСТВЕННОМУ сообщению бота", message.getMessageId());
                        return Mono.just(true);
                    }

                    // CRITICAL: if replied is a forward from primary channel, do NOT treat it as reply to bot.
                    Long primaryChannelId = chatConfig.getPrimaryChannelId();
                    if (primaryChannelId != null) {
                        boolean isForwardFromPrimary = primaryChannelId.equals(replied.getForwardFromChatId())
                                                    || primaryChannelId.equals(replied.getSenderId());
                        if (isForwardFromPrimary) {
                            log.info("🔎 SOURCE CHECK: {} — reply к FORWARD из primary channel, НЕ считаем reply к боту",
                                    message.getMessageId());
                            return Mono.just(false);
                        }
                    }

                    // All other replies (to non-bot messages) are NOT replies to the bot.
                    log.info("🔎 SOURCE CHECK: {} — reply к ЧУЖОМУ сообщению (sender_id={}, isOutgoing={}), НЕ к боту",
                            message.getMessageId(), replied.getSenderId(), replied.isOutgoing());
                    return Mono.just(false);
                })
                .defaultIfEmpty(false); // Reply target not found
    }

    private boolean isOutgoingOrForwardedBotMessage(ChatConfig chatConfig, MessageEntity replied) {
        if (replied.isOutgoing()) {
            return true;
        }
        if (chatConfig.isRespondToForwardedBotMessages()) {
            Long primaryChannelId = chatConfig.getPrimaryChannelId();
            return primaryChannelId != null && (primaryChannelId.equals(replied.getForwardFromChatId()) || primaryChannelId.equals(replied.getSenderId()));
        }
        return false;
    }

    private Mono<MessageEntity> resolveReplyTarget(MessageEntity message) {
        Long replyToMessageId = message.getReplyToMessageId();
        if (replyToMessageId == null) {
            return Mono.empty();
        }
        long lookupChatId = message.getReplyToChatId() != null ? message.getReplyToChatId() : message.getChatId();
        return messageRepository.findByChatIdAndMessageId(lookupChatId, replyToMessageId);
    }

	    private Mono<RateLimitResult> checkRateLimits(long chatId) {
	        return rateLimitsRepository.findByChatConfigChannelChatId(chatId)
	                .map(rateLimits -> {
	                    // All checks below are synchronous.
	                    if (rateLimits.getMaxMessagesPerHour() != null && rateLimiterService.getCurrentHourlyUsage(chatId) >= rateLimits.getMaxMessagesPerHour()) {
	                        return RateLimitResult.reject("Превышен часовой лимит");
	                    }
	                    if (rateLimits.getMaxMessagesPerMinute() != null && rateLimiterService.getCurrentMinuteUsage(chatId) >= rateLimits.getMaxMessagesPerMinute()) {
	                        return RateLimitResult.reject("Превышен минутный лимит");
                    }
                    return RateLimitResult.ok();
                })
	                // If rate limits for chat are not found, assume no limits.
	                .defaultIfEmpty(RateLimitResult.ok());
	    }

    private void incrementRateLimitCounters(long chatId) {
        rateLimiterService.incrementUsageCounters(chatId, 0); // Burst window can be refined if needed
    }

    /**
     * FIXED: method is fully reactive and returns Mono<TriggerEvaluationResult>.
     * Asynchronously finds and evaluates triggers for the message.
     */
    private Mono<TriggerEvaluationResult> evaluateTriggers(long chatId, String messageText, ConversationContext context) {
        // 1. Fetch active triggers as a Flux, already sorted by priority.
        return triggerConditionRepository.findByChatConfigChannelChatIdAndActiveOrderByPriorityDesc(chatId, true)
                .collectList() // Collect to list to log count
                .flatMap(activeConditions -> {
                    if (activeConditions.isEmpty()) {
                        return Mono.just(TriggerEvaluationResult.notTriggered("Нет настроенных триггеров"));
                    }
                    log.info("📋 НАЙДЕНО {} активных триггеров для чата {}: {}", activeConditions.size(), chatId, activeConditions.stream().map(TriggerCondition::getConditionName).toList());

                    // Convert list back to Flux for processing.
                    return Flux.fromIterable(activeConditions)
                            .concatMap(condition -> evaluateCondition(condition, messageText, context, LocalDateTime.now())
                                    .filter(isTriggered -> isTriggered) // Continue only if triggered
                                    .map(isTriggered -> condition) // Map back to TriggerCondition
                            )
                            .next() // Take the FIRST triggered condition
                            .map(condition -> {
                                log.info("✅ ТРИГГЕР СРАБОТАЛ: '{}' для чата {} (приоритет={})",
                                        condition.getConditionName(), chatId, condition.getPriority());
                                return TriggerEvaluationResult.triggered(
                                        condition.getConditionName(),
                                        condition.getPriority(),
                                        condition.getResponseLength(),
                                        condition.getTimeDelaySeconds() != null ? condition.getTimeDelaySeconds() : 0
                                );
                            })
                            .switchIfEmpty(Mono.fromSupplier(() -> {
                                log.info("🚫 РЕШЕНИЕ: триггеры не сработали для чата {}", chatId);
                                return TriggerEvaluationResult.notTriggered("Ни один триггер не сработал");
                            }));
                });
    }

    /**
     * FIXED: method returns Mono<Boolean>.
     * Asynchronously checks all conditions for a single trigger.
     */
    private Mono<Boolean> evaluateCondition(TriggerCondition condition, String messageText, ConversationContext context, LocalDateTime currentTime) {
        // First run fast synchronous checks.
        if (!isActiveTime(condition, currentTime) || (condition.isMentionRequired() && !isMentionDetected(context))) {
            return Mono.just(false);
        }

        // Then run the async minimum-gap check.
        return checkMinimumGap(condition, context)
                .flatMap(gapOk -> {
                    if (!gapOk) {
                        return Mono.just(false); // Gap not satisfied; stop
                    }

                    // Gap satisfied; run remaining synchronous checks.
                    boolean matches = switch (condition.getTriggerType()) {
                        case KEYWORD_MATCH -> evaluateKeywordMatch(condition, messageText);
                        case QUESTION_DETECTED ->
                                context.topic().topicType() == ConversationAnalysisService.TopicType.QUESTION;
                        case RANDOM ->
                                random.nextInt(100) < (condition.getProbabilityPercent() != null ? condition.getProbabilityPercent() : 100);
                        case CONTINUOUS -> true;
                        case CONTEXT_AWARE -> evaluateContextAware(condition, context);
                        default -> {
                            log.warn("Неподдерживаемый тип триггера: {}", condition.getTriggerType());
                            yield false;
                        }
                    };

                    // Apply final probability check.
                    if (matches && condition.getProbabilityPercent() != null && condition.getProbabilityPercent() < 100) {
                        return Mono.just(random.nextInt(100) < condition.getProbabilityPercent());
                    }

                    return Mono.just(matches);
                });
    }

    /**
     * FIXED: method returns Mono<Boolean>.
     */
    private Mono<Boolean> checkMinimumGap(TriggerCondition condition, ConversationContext context) {
        Integer minimumGapMinutes = condition.getMinimumGapMinutes();
        if (minimumGapMinutes == null || minimumGapMinutes <= 0) {
            return Mono.just(true); // No limits
        }

        MessageEntity trigger = context.triggeringMessage();
        if (trigger == null || trigger.getDate() == null) {
            return Mono.just(true);
        }

        // findLastBotMessageBeforeTrigger is async now.
        return findLastBotMessageBeforeTrigger(context)
                .map(lastBotMessage -> {
                    Duration gap = Duration.between(lastBotMessage.getDate(), trigger.getDate());
                    long secondsSinceLastBotMessage = Math.max(0, gap.getSeconds());
                    long requiredSeconds = minimumGapMinutes * 60L;

                    if (secondsSinceLastBotMessage < requiredSeconds) {
                        log.debug("⏱️ Триггер '{}' заблокирован: прошло {}, требуется {} мин",
                                condition.getConditionName(), formatDuration(secondsSinceLastBotMessage), minimumGapMinutes);
                        return false;
                    }
                    log.debug("⏱️ Триггер '{}' прошёл проверку интервала: {}, требуется {} мин",
                            condition.getConditionName(),
                            formatDuration(secondsSinceLastBotMessage),
                            minimumGapMinutes);
                    return true;
                })
                .defaultIfEmpty(true); // Allow if last bot message not found
    }

    /**
     * Checks trigger active time.
     */
    private boolean isActiveTime(TriggerCondition condition, LocalDateTime currentTime) {
        // Day-of-week check.
        String activeDays = condition.getActiveDaysOfWeek();
        if (activeDays != null && !activeDays.isBlank()) {
            int currentDayOfWeek = currentTime.getDayOfWeek().getValue(); // Monday = 1, Sunday = 7
            List<String> allowedDays = Arrays.asList(activeDays.split(","));
            if (!allowedDays.contains(String.valueOf(currentDayOfWeek))) {
                return false;
            }
        }

        // Time-of-day check.
        LocalTime activeStart = condition.getActiveHoursStart();
        LocalTime activeEnd = condition.getActiveHoursEnd();

        if (activeStart != null && activeEnd != null) {
            LocalTime currentTimeOfDay = currentTime.toLocalTime();

            if (activeStart.isBefore(activeEnd)) {
                // Normal range (for example, 09:00 - 17:00).
                return !currentTimeOfDay.isBefore(activeStart) && !currentTimeOfDay.isAfter(activeEnd);
            } else {
                // Crosses midnight (for example, 22:00 - 06:00).
                return !currentTimeOfDay.isBefore(activeStart) || !currentTimeOfDay.isAfter(activeEnd);
            }
        }

        return true;
    }

    private String formatDuration(long totalSeconds) {
        long minutes = totalSeconds / 60;
        long seconds = totalSeconds % 60;
        if (minutes <= 0) {
            return seconds + " сек";
        }
        if (seconds == 0) {
            return minutes + " мин";
        }
        return minutes + " мин " + seconds + " сек";
    }

    /**
     * Checks whether a bot mention is present in the message.
     */
    private boolean isMentionDetected(ConversationContext context) {
        // Simple rule: private chats always count as mention.
        // In groups, look for @username or a reply to a bot message.
        long chatId = context.triggeringMessage().getChatId();

        // Negative chat ID means group/channel.
        if (chatId < 0) {
            String messageText = context.triggeringMessage().getContent();
            if (messageText == null) {
                return false;
            }

            // Look for @bot_username or common patterns.
            String lowerText = messageText.toLowerCase(Locale.ROOT);
            return lowerText.contains("@") ||
                    lowerText.contains("бот") ||
                    lowerText.contains("bot") ||
                    messageText.contains("@");
        } else {
            // Private chat always counts as mention.
            return true;
        }
    }

    /**
     * Checks keyword matches.
     */
    private boolean evaluateKeywordMatch(TriggerCondition condition, String messageText) {
        String keywords = condition.getKeywords();
        if (keywords == null || keywords.isBlank() || messageText == null || messageText.isBlank()) {
            return false;
        }

        String[] keywordList = keywords.split(",");
        String lowerMessageText = messageText.toLowerCase(Locale.ROOT);

        for (String keyword : keywordList) {
            String trimmedKeyword = keyword.trim().toLowerCase(Locale.ROOT);
            if (!trimmedKeyword.isEmpty() && lowerMessageText.contains(trimmedKeyword)) {
                log.trace("Найдено ключевое слово '{}' в сообщении", trimmedKeyword);
                return true;
            }
        }

        return false;
    }

    /**
     * Checks context-aware trigger.
     */
    private boolean evaluateContextAware(TriggerCondition condition, ConversationContext context) {
        // Simple logic based on topic type.
        return switch (context.topic().topicType()) {
            case QUESTION -> true;
            case GREETING -> true;
            case INFORMATION -> context.topic().complexity() == TopicComplexity.HIGH;
            case DISCUSSION -> context.activity().messagesPerMinute() > 1.0;
            case CASUAL -> false;
        };
    }

    private ResponseIntent determineResponseIntent(ConversationContext context) {
        return switch (context.topic().topicType()) {
            case QUESTION -> ResponseIntent.ANSWER;
            case GREETING -> ResponseIntent.GREET_BACK;
            case DISCUSSION -> ResponseIntent.CONTRIBUTE;
            case INFORMATION -> ResponseIntent.COMMENT;
            case CASUAL -> ResponseIntent.CASUAL_CHAT;
        };
    }

    private ResponseTone determineResponseTone(ConversationContext context) {
        if (context.activity().messagesPerMinute() > 3.0) {
            return ResponseTone.BRIEF;
        }
        return switch (context.topic().complexity()) {
            case HIGH -> ResponseTone.THOUGHTFUL;
            case MEDIUM -> ResponseTone.FRIENDLY;
            case LOW -> ResponseTone.CASUAL;
        };
    }


    public enum ResponseIntent {
        ANSWER,         // Answer the question
        GREET_BACK,     // Reply to a greeting
        CONTRIBUTE,     // Contribute to the discussion
        COMMENT,        // Comment on information
        CASUAL_CHAT     // Casual chat
    }

    public enum ResponseTone {
        BRIEF,          // Short
        CASUAL,         // Casual
        FRIENDLY,       // Friendly
        THOUGHTFUL      // Thoughtful
    }

    public record ResponseDecision(
            boolean shouldRespond,
            double confidence,
            ResponseIntent intent,
            ResponseTone tone,
            ResponseLength responseLength,
            int delaySeconds,
            String reason
    ) {
        public static ResponseDecision respond(double confidence, ResponseIntent intent, ResponseTone tone, ResponseLength responseLength, int delaySeconds) {
            return new ResponseDecision(true, confidence, intent, tone, responseLength, delaySeconds, null);
        }

        public static ResponseDecision skip(String reason) {
            return new ResponseDecision(false, 0.0, null, null, null, 0, reason);
        }
    }

    /**
     * Rate limit check result.
     */
    private record RateLimitResult(
            boolean allowed,
            String reason
    ) {
        public static RateLimitResult ok() {
            return new RateLimitResult(true, null);
        }

        public static RateLimitResult reject(String reason) {
            return new RateLimitResult(false, reason);
        }
    }

    /**
     * Trigger evaluation result.
     */
    private record TriggerEvaluationResult(
            boolean triggered,
            String triggerName,
            int priority,
            ResponseLength responseLength,
            int delaySeconds,
            String reason
    ) {
        public static TriggerEvaluationResult triggered(String triggerName, int priority, ResponseLength responseLength, int delaySeconds) {
            return new TriggerEvaluationResult(true, triggerName, priority, responseLength, delaySeconds, null);
        }

        public static TriggerEvaluationResult notTriggered(String reason) {
            return new TriggerEvaluationResult(false, null, 0, null, 0, reason);
        }
    }
}
