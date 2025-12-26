package io.github.sekator778.personastandin.service.humanization;

import io.github.sekator778.personastandin.domain.ResponseIntent;
import io.github.sekator778.personastandin.dto.MessageContextDto;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Implementation of natural language processing for humanization.
 */
@Service
public class NaturalLanguageProcessorImpl implements NaturalLanguageProcessor {
    
    // Intent detection patterns
    private static final Map<ResponseIntent, List<Pattern>> INTENT_PATTERNS = Map.of(
            ResponseIntent.GREETING, List.of(
                    Pattern.compile("\\b(привіт|привет|hello|hi|вітаю|добрий день|доброго ранку)\\b", Pattern.CASE_INSENSITIVE)
            ),
            ResponseIntent.BOT_DENIAL, List.of(
                    Pattern.compile("\\b(are you (a )?bot|ти бот|ви бот|are you ai|artificial intelligence)\\b", Pattern.CASE_INSENSITIVE),
                    Pattern.compile("\\b(are you real|are you human|що ти таке|хто ти|ті хто)\\b", Pattern.CASE_INSENSITIVE)
            ),
            ResponseIntent.CLARIFICATION, List.of(
                    Pattern.compile("\\b(що|what|як|how|чому|why|коли|when|де|where)\\b", Pattern.CASE_INSENSITIVE),
                    Pattern.compile("\\b(можеш пояснити|can you explain|не зрозуміло|unclear)\\b", Pattern.CASE_INSENSITIVE)
            ),
            ResponseIntent.HUMOR, List.of(
                    Pattern.compile("\\b(жарт|joke|смішно|funny|ха-ха|lol|😂|🤣)\\b", Pattern.CASE_INSENSITIVE)
            ),
            ResponseIntent.EMPATHY, List.of(
                    Pattern.compile("\\b(сумно|sad|важко|difficult|болить|hurt|переживаю|worry)\\b", Pattern.CASE_INSENSITIVE)
            )
    );
    
    // Emotional tone indicators
    private static final Map<String, List<String>> EMOTIONAL_INDICATORS = Map.of(
            "positive", List.of("добре", "чудово", "супер", "класно", "відмінно", "great", "awesome", "excellent", "😊", "😄", "👍", "❤️"),
            "negative", List.of("погано", "жахливо", "сумно", "важко", "terrible", "awful", "sad", "bad", "😢", "😞", "😠", "💔"),
            "neutral", List.of("нормально", "так", "добре", "ok", "okay", "fine"),
            "excited", List.of("wow", "вау", "неймовірно", "amazing", "incredible", "!!!", "😍", "🤩", "🔥"),
            "confused", List.of("не розумію", "незрозуміло", "що", "confused", "huh", "?", "🤔", "😕")
    );
    
    // Suspicious/probing patterns
    private static final List<Pattern> SUSPICIOUS_PATTERNS = List.of(
            Pattern.compile("\\b(test|тест|перевірка|check|prove|доведи)\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\b(are you|ти|ви).*(real|справжній|людина|human|bot|бот|ai|штучний)\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\b(chatgpt|gpt|openai|artificial intelligence|штучний інтелект)\\b", Pattern.CASE_INSENSITIVE)
    );
    
    // Communication style indicators
    private static final Map<String, List<String>> STYLE_INDICATORS = Map.of(
            "formal", List.of("ви", "ваш", "будь ласка", "дякую", "вибачте", "шановний"),
            "casual", List.of("ти", "твій", "плиз", "спс", "привіт", "пока", "круто"),
            "professional", List.of("розгляну", "аналізую", "рекомендую", "пропоную", "consider", "analyze"),
            "friendly", List.of("друже", "братан", "дружище", "buddy", "mate", "😊", "😄"),
            "direct", List.of("коротко", "швидко", "просто", "briefly", "quick", "simple")
    );

    @Override
    public ResponseIntent detectIntent(String message, MessageContextDto context) {
        String lowerMessage = message.toLowerCase();
        
        // Check for bot detection first (highest priority)
        if (context.containsBotDetectionKeywords()) {
            return ResponseIntent.BOT_DENIAL;
        }
        
        // Check each intent pattern
        for (Map.Entry<ResponseIntent, List<Pattern>> entry : INTENT_PATTERNS.entrySet()) {
            for (Pattern pattern : entry.getValue()) {
                if (pattern.matcher(lowerMessage).find()) {
                    return entry.getKey();
                }
            }
        }
        
        // Context-based intent detection
        if (context.isFollowUpQuestion()) {
            return ResponseIntent.CLARIFICATION;
        }
        
        if (context.getConversationDepth() == 1) {
            return ResponseIntent.GREETING;
        }
        
        if (context.containsQuestionWords()) {
            return ResponseIntent.CLARIFICATION;
        }
        
        // Analyze emotional content
        String emotion = analyzeEmotionalTone(message);
        return switch (emotion) {
            case "positive", "excited" -> ResponseIntent.ENTHUSIASM;
            case "negative" -> ResponseIntent.EMPATHY;
            case "confused" -> ResponseIntent.CLARIFICATION;
            default -> ResponseIntent.GENERAL;
        };
    }

    @Override
    public String analyzeEmotionalTone(String message) {
        String lowerMessage = message.toLowerCase();
        Map<String, Integer> emotionScores = new HashMap<>();
        
        // Score each emotion based on indicators
        for (Map.Entry<String, List<String>> entry : EMOTIONAL_INDICATORS.entrySet()) {
            int score = 0;
            for (String indicator : entry.getValue()) {
                if (lowerMessage.contains(indicator)) {
                    score++;
                }
            }
            emotionScores.put(entry.getKey(), score);
        }
        
        // Return emotion with highest score
        return emotionScores.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse("neutral");
    }

    @Override
    public double calculateSuspicionLevel(String message) {
        String lowerMessage = message.toLowerCase();
        double suspicion = 0.0;
        
        // Check suspicious patterns
        for (Pattern pattern : SUSPICIOUS_PATTERNS) {
            if (pattern.matcher(lowerMessage).find()) {
                suspicion += 0.3;
            }
        }
        
        // Additional suspicion indicators
        if (lowerMessage.contains("bot")) suspicion += 0.3;
        if (lowerMessage.contains("ai") || lowerMessage.contains("artificial")) suspicion += 0.4;
        if (lowerMessage.contains("real") || lowerMessage.contains("human")) suspicion += 0.2;
        if (lowerMessage.contains("test") || lowerMessage.contains("тест")) suspicion += 0.2;
        if (lowerMessage.contains("prove") || lowerMessage.contains("доведи")) suspicion += 0.3;
        
        // Question patterns
        if (lowerMessage.contains("are you")) suspicion += 0.3;
        if (lowerMessage.contains("what are")) suspicion += 0.2;
        
        // Multiple question marks increase suspicion
        long questionMarks = message.chars().filter(ch -> ch == '?').count();
        if (questionMarks > 2) suspicion += 0.2;
        
        return Math.min(1.0, suspicion);
    }

    @Override
    public String extractMainTopic(String message) {
        String lowerMessage = message.toLowerCase();
        
        // Common topic keywords
        Map<String, List<String>> topicKeywords = Map.of(
                "technology", List.of("технологія", "програма", "комп'ютер", "інтернет", "software", "tech"),
                "weather", List.of("погода", "дощ", "сонце", "хмарно", "weather", "rain", "sun"),
                "food", List.of("їжа", "їсти", "ресторан", "кухня", "food", "eat", "restaurant"),
                "work", List.of("робота", "офіс", "проект", "завдання", "work", "office", "project"),
                "health", List.of("здоров'я", "лікар", "хвороба", "health", "doctor", "illness"),
                "entertainment", List.of("фільм", "музика", "гра", "movie", "music", "game"),
                "travel", List.of("подорож", "відпустка", "країна", "travel", "vacation", "country")
        );
        
        // Find topic with most matches
        String bestTopic = "general";
        int maxMatches = 0;
        
        for (Map.Entry<String, List<String>> entry : topicKeywords.entrySet()) {
            int matches = 0;
            for (String keyword : entry.getValue()) {
                if (lowerMessage.contains(keyword)) {
                    matches++;
                }
            }
            if (matches > maxMatches) {
                maxMatches = matches;
                bestTopic = entry.getKey();
            }
        }
        
        return bestTopic;
    }

    @Override
    public String determineConversationPhase(String message, MessageContextDto context) {
        String lowerMessage = message.toLowerCase();
        
        // Greeting phase
        if (context.getConversationDepth() <= 2 && 
            (lowerMessage.contains("привіт") || lowerMessage.contains("hello") || 
             lowerMessage.contains("добрий") || lowerMessage.contains("hi"))) {
            return "greeting";
        }
        
        // Closing phase
        if (lowerMessage.contains("дякую") || lowerMessage.contains("пока") || 
            lowerMessage.contains("до побачення") || lowerMessage.contains("bye") ||
            lowerMessage.contains("thanks") || lowerMessage.contains("goodbye")) {
            return "closing";
        }
        
        // Main conversation
        return "main";
    }

    @Override
    public boolean isFollowUpQuestion(String message, MessageContextDto context) {
        String lowerMessage = message.toLowerCase();
        
        // Follow-up indicators
        boolean hasFollowUpWords = lowerMessage.contains("а ще") || 
                                  lowerMessage.contains("також") ||
                                  lowerMessage.contains("also") ||
                                  lowerMessage.contains("and") ||
                                  lowerMessage.contains("а що");
        
        // Question indicators
        boolean hasQuestionWords = lowerMessage.contains("що") ||
                                  lowerMessage.contains("як") ||
                                  lowerMessage.contains("чому") ||
                                  lowerMessage.contains("what") ||
                                  lowerMessage.contains("how") ||
                                  lowerMessage.contains("why");
        
        // Check if this is part of an ongoing conversation
        boolean isOngoingConversation = context.getConversationDepth() > 2;
        
        return (hasFollowUpWords || (hasQuestionWords && isOngoingConversation)) &&
               context.containsQuestionWords();
    }

    @Override
    public int analyzeComplexityLevel(String message) {
        int complexity = 1; // Base level
        
        // Length-based complexity
        if (message.length() > 100) complexity++;
        if (message.length() > 200) complexity++;
        
        // Sentence structure complexity
        long sentences = message.chars().filter(ch -> ch == '.' || ch == '!' || ch == '?').count();
        if (sentences > 2) complexity++;
        
        // Vocabulary complexity indicators
        String lowerMessage = message.toLowerCase();
        List<String> complexWords = List.of(
                "проте", "однак", "відповідно", "зокрема", "наприклад",
                "however", "therefore", "specifically", "particularly", "consequently"
        );
        
        for (String word : complexWords) {
            if (lowerMessage.contains(word)) {
                complexity++;
                break;
            }
        }
        
        // Technical terms
        if (lowerMessage.matches(".*\\b(API|HTTP|JSON|SQL|алгоритм|архітектура)\\b.*")) {
            complexity++;
        }
        
        return Math.min(5, complexity);
    }

    @Override
    public String detectCommunicationStyle(String message) {
        String lowerMessage = message.toLowerCase();
        Map<String, Integer> styleScores = new HashMap<>();
        
        // Score each style based on indicators
        for (Map.Entry<String, List<String>> entry : STYLE_INDICATORS.entrySet()) {
            int score = 0;
            for (String indicator : entry.getValue()) {
                if (lowerMessage.contains(indicator)) {
                    score++;
                }
            }
            styleScores.put(entry.getKey(), score);
        }
        
        // Additional style detection
        
        // Formal indicators
        if (lowerMessage.contains("ви ") || lowerMessage.contains("ваш")) {
            styleScores.put("formal", styleScores.getOrDefault("formal", 0) + 2);
        }
        
        // Casual indicators
        if (lowerMessage.contains("ти ") || lowerMessage.contains("твій")) {
            styleScores.put("casual", styleScores.getOrDefault("casual", 0) + 2);
        }
        
        // Professional indicators
        if (message.length() > 150 && !lowerMessage.matches(".*[😀-🙏].*")) {
            styleScores.put("professional", styleScores.getOrDefault("professional", 0) + 1);
        }
        
        // Friendly indicators (emojis)
        if (lowerMessage.matches(".*[😀-🙏].*")) {
            styleScores.put("friendly", styleScores.getOrDefault("friendly", 0) + 2);
        }
        
        // Direct indicators (short messages, imperatives)
        if (message.length() < 50 && !message.contains("?")) {
            styleScores.put("direct", styleScores.getOrDefault("direct", 0) + 1);
        }
        
        // Return style with highest score
        return styleScores.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse("casual");
    }

    @Override
    public double calculateEmotionalIntensity(String message) {
        double intensity = 0.0;
        
        // Emoji intensity
        long emojiCount = message.chars()
                .filter(ch -> ch >= 0x1F600 && ch <= 0x1F64F || // Emoticons
                             ch >= 0x1F300 && ch <= 0x1F5FF || // Misc symbols
                             ch >= 0x1F680 && ch <= 0x1F6FF || // Transport
                             ch >= 0x2600 && ch <= 0x26FF)     // Misc symbols
                .count();
        intensity += emojiCount * 0.2;
        
        // Punctuation intensity
        long exclamations = message.chars().filter(ch -> ch == '!').count();
        intensity += exclamations * 0.1;
        
        long questionMarks = message.chars().filter(ch -> ch == '?').count();
        intensity += questionMarks * 0.05;
        
        // Caps intensity
        long capsCount = message.chars().filter(Character::isUpperCase).count();
        double capsRatio = (double) capsCount / message.length();
        if (capsRatio > 0.3) intensity += 0.3; // LOTS OF CAPS
        
        // Repetitive punctuation
        if (message.contains("!!!") || message.contains("???")) {
            intensity += 0.2;
        }
        
        // Emotional words
        String lowerMessage = message.toLowerCase();
        List<String> intensiveWords = List.of(
                "дуже", "надзвичайно", "неймовірно", "фантастично",
                "very", "extremely", "incredibly", "fantastic", "amazing"
        );
        
        for (String word : intensiveWords) {
            if (lowerMessage.contains(word)) {
                intensity += 0.1;
            }
        }
        
        return Math.min(1.0, intensity);
    }
}