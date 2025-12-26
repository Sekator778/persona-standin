package io.github.sekator778.personastandin.service.humanization;

import io.github.sekator778.personastandin.domain.UserCommunicationProfile;
import io.github.sekator778.personastandin.dto.MessageContextDto;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Service for managing natural response timing and flow control.
 */
public interface ResponseTimingService {

    /**
     * Calculates a natural response delay based on multiple factors.
     * @param originalUserMessage The user's message.
     * @param botResponse The planned response from the bot.
     * @param userId The user's ID.
     * @param context The message context.
     * @return The calculated delay in milliseconds.
     */
    Mono<Integer> calculateResponseDelay(String originalUserMessage, String botResponse, Long userId, MessageContextDto context);

    /**
     * Calculates a natural typing indicator duration.
     * @param botResponse The planned response from the bot.
     * @param userId The user's ID.
     * @return The duration in milliseconds.
     */
    Mono<Integer> calculateTypingDuration(String botResponse, Long userId);

    /**
     * Determines if a long response should be split into multiple messages.
     * @param response The response text.
     * @param profile The user's communication profile.
     * @return true if the message should be split.
     */
    boolean shouldSplitResponse(String response, UserCommunicationProfile profile);

    /**
     * Splits a long response into a list of smaller, more natural messages.
     * @param response The response text to split.
     * @return A list of message parts.
     */
    List<String> splitIntoNaturalMessages(String response);
}