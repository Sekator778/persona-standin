package io.github.sekator778.personastandin.dto;

/**
 * DTO for user-specific timing configuration
 */
public record TimingConfigurationDto(
        Long userId,
        String responseSpeedPreference, // quick, moderate, thoughtful
        int baseTypingSpeed, // characters per second
        double thinkingTimeFactor, // multiplier for thinking time
        boolean prefersImmediateResponses,
        int maxAcceptableDelay, // milliseconds
        int minResponseDelay, // milliseconds
        boolean allowsPauseMessages,
        String timeZone,
        String mostActiveTime // morning, afternoon, evening, night
) {
    
    /**
     * Create default timing configuration
     */
    public static TimingConfigurationDto defaultConfig(Long userId) {
        return new TimingConfigurationDto(
                userId,
                "moderate",
                15, // 15 chars per second typing speed
                1.0, // normal thinking time
                false,
                8000, // max 8 seconds delay
                1000, // min 1 second delay
                true, // allows pause messages
                "UTC",
                "all_day"
        );
    }
    
    /**
     * Create quick response configuration
     */
    public static TimingConfigurationDto quickConfig(Long userId) {
        return new TimingConfigurationDto(
                userId,
                "quick",
                25, // faster typing
                0.5, // less thinking time
                true,
                3000, // max 3 seconds
                500, // min 0.5 seconds
                false, // no pause messages
                "UTC",
                "all_day"
        );
    }
    
    /**
     * Create thoughtful response configuration
     */
    public static TimingConfigurationDto thoughtfulConfig(Long userId) {
        return new TimingConfigurationDto(
                userId,
                "thoughtful",
                10, // slower typing
                2.0, // more thinking time
                false,
                15000, // max 15 seconds
                2000, // min 2 seconds
                true, // allows pause messages
                "UTC",
                "all_day"
        );
    }
    
    /**
     * Get typing duration for given text length
     */
    public int getTypingDuration(int textLength) {
        return Math.max(500, (textLength * 1000) / baseTypingSpeed);
    }
    
    /**
     * Get thinking time for message complexity
     */
    public int getThinkingTime(int complexityLevel) {
        int baseThinking = complexityLevel * 1000; // 1 second per complexity level
        return (int) (baseThinking * thinkingTimeFactor);
    }
    
    /**
     * Check if delay is within acceptable range
     */
    public boolean isAcceptableDelay(int delay) {
        return delay >= minResponseDelay && delay <= maxAcceptableDelay;
    }
    
    /**
     * Adjust delay to fit within acceptable range
     */
    public int adjustToAcceptableRange(int delay) {
        return Math.max(minResponseDelay, Math.min(maxAcceptableDelay, delay));
    }
}