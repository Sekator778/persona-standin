package io.github.sekator778.personastandin.service.processing;

import io.github.sekator778.personastandin.domain.TriggerCondition;
import io.github.sekator778.personastandin.domain.TriggerType;
import io.github.sekator778.personastandin.repository.TriggerConditionRepository;
import io.github.sekator778.personastandin.util.MessageUtils;
import it.tdlight.jni.TdApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.regex.Pattern;

/**
 * Service responsible for evaluating trigger conditions for incoming messages
 * Supports various trigger types including keywords, mentions, time-based, and probability triggers
 */
@Service
public class MessageTriggerService {
    
    private static final Logger log = LoggerFactory.getLogger(MessageTriggerService.class);
    private static final Duration REPOSITORY_TIMEOUT = Duration.ofSeconds(5);
    
    private final TriggerConditionRepository triggerConditionRepository;
    private final Random random = new Random();
    
    // Legacy mention detection - removed specific name patterns
    
    public MessageTriggerService(TriggerConditionRepository triggerConditionRepository) {
        this.triggerConditionRepository = triggerConditionRepository;
    }
    
    /**
     * Evaluates all trigger conditions for a chat and determines if message should trigger response
     */
    public TriggerEvaluationResult evaluateTriggers(long chatId, TdApi.Message message, boolean isMention) {
        log.debug("[Chat {}] Evaluating triggers for message {}", chatId, message.id);
        
        List<TriggerCondition> activeConditions = triggerConditionRepository
                .findByChatConfigChannelChatIdAndActiveOrderByPriorityDesc(chatId, true)
                .collectList()
                .blockOptional(REPOSITORY_TIMEOUT)
                .orElse(List.of());
        
        if (activeConditions.isEmpty()) {
            log.info("[Chat {}] ❌ NO TRIGGER CONDITIONS configured for this chat!", chatId);
            // Fallback to legacy mention detection if no triggers configured
            if (shouldProcessForLlmLegacy(message, isMention)) {
                log.info("[Chat {}] ✅ Using legacy mention detection - TRIGGERED (isMention={})", chatId, isMention);
                return TriggerEvaluationResult.triggered("legacy_mention", 100);
            } else {
                log.info("[Chat {}] ❌ Legacy detection - NOT TRIGGERED (isMention={})", chatId, isMention);
                return TriggerEvaluationResult.notTriggered();
            }
        }
        
        String messageText = MessageUtils.extractMessageText(message);
        LocalDateTime now = LocalDateTime.now();
        
        log.info("[Chat {}] 📋 Found {} active trigger conditions: {}", chatId, activeConditions.size(),
                activeConditions.stream().map(TriggerCondition::getConditionName).toList());
        
        // Evaluate conditions by priority (highest first)
        for (TriggerCondition condition : activeConditions) {
            log.debug("[Chat {}] 🔍 Evaluating condition '{}' (type={}, priority={}, mentionRequired={})", 
                     chatId, condition.getConditionName(), condition.getTriggerType(), 
                     condition.getPriority(), condition.isMentionRequired());
            
            if (evaluateCondition(condition, messageText, isMention, now)) {
                log.info("[Chat {}] ✅ TRIGGER MATCHED: '{}' for message {} (priority={})", 
                        chatId, condition.getConditionName(), message.id, condition.getPriority());
                return TriggerEvaluationResult.triggered(condition.getConditionName(), condition.getPriority());
            } else {
                log.debug("[Chat {}] ❌ Condition '{}' did not match", chatId, condition.getConditionName());
            }
        }
        
        log.info("[Chat {}] ❌ NO TRIGGER CONDITIONS MATCHED for message {} (text: '{}')", 
                 chatId, message.id, messageText != null && messageText.length() > 50 ? 
                 messageText.substring(0, 50) + "..." : messageText);
        return TriggerEvaluationResult.notTriggered();
    }
    
    /**
     * Evaluates a single trigger condition
     */
    private boolean evaluateCondition(TriggerCondition condition, String messageText, 
                                    boolean isMention, LocalDateTime currentTime) {
        
        // Check if condition is active during current time
        if (!isActiveTime(condition, currentTime)) {
            log.debug("❌ Condition '{}' not active at current time", condition.getConditionName());
            return false;
        }
        
        // Check mention requirement
        if (condition.isMentionRequired() && !isMention) {
            log.debug("❌ Condition '{}' requires mention but message is not a mention", condition.getConditionName());
            return false;
        }
        
        // Evaluate based on trigger type
        boolean matches = switch (condition.getTriggerType()) {
            case KEYWORD_MATCH -> evaluateKeywordMatch(condition, messageText);
            case MENTION_ONLY -> isMention;
            case RANDOM -> evaluateRandomTrigger(condition);
            case CONTINUOUS -> true; // Always triggers (rate limiting handled elsewhere)
            case QUESTION_DETECTED -> evaluateQuestionDetection(messageText);
            default -> {
                log.warn("Unsupported trigger type: {} for condition '{}'", 
                        condition.getTriggerType(), condition.getConditionName());
                yield false;
            }
        };
        
        // Apply probability filter if condition matches
        if (matches && condition.getProbabilityPercent() != null && condition.getProbabilityPercent() < 100) {
            int randomValue = random.nextInt(100) + 1;
            matches = randomValue <= condition.getProbabilityPercent();
            log.trace("Condition '{}' probability check: {} <= {} = {}", 
                    condition.getConditionName(), randomValue, condition.getProbabilityPercent(), matches);
        }
        
        return matches;
    }
    
    /**
     * Evaluates keyword matching trigger
     */
    private boolean evaluateKeywordMatch(TriggerCondition condition, String messageText) {
        String keywords = condition.getKeywords();
        if (keywords == null || keywords.isBlank() || messageText == null || messageText.isBlank()) {
            return false;
        }
        
        String[] keywordList = keywords.split(",");
        String lowerMessageText = messageText.toLowerCase();
        
        for (String keyword : keywordList) {
            String trimmedKeyword = keyword.trim().toLowerCase();
            if (!trimmedKeyword.isEmpty() && lowerMessageText.contains(trimmedKeyword)) {
                log.trace("Keyword '{}' found in message text", trimmedKeyword);
                return true;
            }
        }
        
        return false;
    }
    
    /**
     * Evaluates random probability trigger
     */
    private boolean evaluateRandomTrigger(TriggerCondition condition) {
        Integer probability = condition.getProbabilityPercent();
        if (probability == null || probability <= 0) {
            return false;
        }
        
        int randomValue = random.nextInt(100) + 1;
        boolean triggered = randomValue <= probability;
        log.trace("Random trigger evaluation: {} <= {} = {}", randomValue, probability, triggered);
        return triggered;
    }
    
    /**
     * Evaluates question detection trigger
     */
    private boolean evaluateQuestionDetection(String messageText) {
        if (messageText == null || messageText.isBlank()) {
            return false;
        }
        
        // Simple question detection - contains question mark or starts with question words
        String lowerText = messageText.toLowerCase().trim();
        
        // Check for question mark
        if (messageText.contains("?") || messageText.contains("？")) {
            return true;
        }
        
        // Check for question words (Ukrainian/Russian/English)
        String[] questionWords = {
            "що", "як", "де", "коли", "чому", "хто", "скільки", "який", "яка", "яке", "які",
            "что", "как", "где", "когда", "почему", "кто", "сколько", "какой", "какая", "какое", "какие",
            "what", "how", "where", "when", "why", "who", "which", "whose"
        };
        
        for (String questionWord : questionWords) {
            if (lowerText.startsWith(questionWord + " ") || lowerText.equals(questionWord)) {
                return true;
            }
        }
        
        return false;
    }
    
    /**
     * Checks if condition is active during current time
     */
    private boolean isActiveTime(TriggerCondition condition, LocalDateTime currentTime) {
        // Check day of week
        String activeDays = condition.getActiveDaysOfWeek();
        if (activeDays != null && !activeDays.isBlank()) {
            int currentDayOfWeek = currentTime.getDayOfWeek().getValue(); // Monday = 1, Sunday = 7
            List<String> allowedDays = Arrays.asList(activeDays.split(","));
            if (!allowedDays.contains(String.valueOf(currentDayOfWeek))) {
                return false;
            }
        }
        
        // Check time range
        LocalTime activeStart = condition.getActiveHoursStart();
        LocalTime activeEnd = condition.getActiveHoursEnd();
        
        if (activeStart != null && activeEnd != null) {
            LocalTime currentTimeOfDay = currentTime.toLocalTime();
            
            if (activeStart.isBefore(activeEnd)) {
                // Same day range (e.g., 09:00 - 17:00)
                return !currentTimeOfDay.isBefore(activeStart) && !currentTimeOfDay.isAfter(activeEnd);
            } else {
                // Cross-midnight range (e.g., 22:00 - 06:00)
                return !currentTimeOfDay.isBefore(activeStart) || !currentTimeOfDay.isAfter(activeEnd);
            }
        }
        
        return true;
    }
    
    /**
     * Extracts text content from message
     */
    /**
     * @deprecated Use {@link MessageUtils#extractMessageText(TdApi.Message)} instead
     */
    @Deprecated(since = "1.0", forRemoval = true)
    private String extractMessageText(TdApi.Message message) {
        return MessageUtils.extractMessageText(message);
    }
    
    /**
     * Legacy method for backward compatibility with simple mention detection
     */
    private boolean shouldProcessForLlmLegacy(TdApi.Message message, boolean isMention) {
        // Legacy detection now only processes based on isMention flag
        // which should be determined by chat type (private chats = always mention)
        return isMention;
    }
    
    /**
     * Result of trigger evaluation
     */
    public static class TriggerEvaluationResult {
        private final boolean triggered;
        private final String triggerName;
        private final int priority;
        
        private TriggerEvaluationResult(boolean triggered, String triggerName, int priority) {
            this.triggered = triggered;
            this.triggerName = triggerName;
            this.priority = priority;
        }
        
        public static TriggerEvaluationResult triggered(String triggerName, int priority) {
            return new TriggerEvaluationResult(true, triggerName, priority);
        }
        
        public static TriggerEvaluationResult notTriggered() {
            return new TriggerEvaluationResult(false, null, 0);
        }
        
        public boolean isTriggered() { return triggered; }
        public String getTriggerName() { return triggerName; }
        public int getPriority() { return priority; }
        
        @Override
        public String toString() {
            return triggered 
                ? String.format("TriggerResult{triggered=true, name='%s', priority=%d}", triggerName, priority)
                : "TriggerResult{triggered=false}";
        }
    }
}
