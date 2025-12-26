package io.github.sekator778.personastandin.service.humanization;

import io.github.sekator778.personastandin.domain.ResponseIntent;
import io.github.sekator778.personastandin.dto.MessageContextDto;

/**
 * Service for natural language processing and intent detection.
 * Analyzes messages for emotional content, intent, and context.
 */
public interface NaturalLanguageProcessor {
    
    /**
     * Detect the intent of a message for appropriate response variation
     */
    ResponseIntent detectIntent(String message, MessageContextDto context);
    
    /**
     * Analyze emotional tone of a message
     */
    String analyzeEmotionalTone(String message);
    
    /**
     * Detect if message contains suspicious/probing patterns
     */
    double calculateSuspicionLevel(String message);
    
    /**
     * Extract key topics/themes from message
     */
    String extractMainTopic(String message);
    
    /**
     * Determine conversation phase (greeting, main, closing)
     */
    String determineConversationPhase(String message, MessageContextDto context);
    
    /**
     * Check if message is a follow-up question
     */
    boolean isFollowUpQuestion(String message, MessageContextDto context);
    
    /**
     * Analyze message complexity level
     */
    int analyzeComplexityLevel(String message);
    
    /**
     * Detect user's preferred communication style from message
     */
    String detectCommunicationStyle(String message);
    
    /**
     * Extract emotional indicators (emojis, exclamations, etc.)
     */
    double calculateEmotionalIntensity(String message);
}