package io.github.sekator778.personastandin.service.generation;

import io.github.sekator778.personastandin.service.decision.ResponseDecisionEngine.ResponseTone;
import io.github.sekator778.personastandin.service.decision.ConversationAnalysisService.ConversationContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.util.regex.Pattern;

/**
 * Post-processes responses for a more natural tone.
 * Applies human-like patterns and removes obvious AI traces.
 */
@Service
public final class ResponseNaturalizationService {

    private static final Logger log = LoggerFactory.getLogger(ResponseNaturalizationService.class);

    private static final Pattern EMOJI_PATTERN = Pattern.compile("[\\uD83C-\\uDBFF\\uDC00-\\uDFFF]+");
    private static final Pattern LAUGH_PATTERN = Pattern.compile("(?iu)^(ха-ха|хаха|аха|ахаха|ха ха|ой|ух ты|оу|ох)[\\p{Punct}\\s]*");

    /**
     * Post-processes the response for naturalness.
     */
    public Mono<String> naturalize(String rawResponse, ConversationContext context, ResponseTone tone) {
        log.info("🎨 НАТУРАЛИЗАЦИЯ: обрабатываем ответ длиной {} символов", rawResponse.length());
        log.debug("📝 ИСХОДНЫЙ ОТВЕТ: '{}'", truncateForLog(rawResponse));
        
        return Mono.fromCallable(() -> {
            String processed = rawResponse;
            
            // Step 1: remove AI patterns.
            processed = removeAiPatterns(processed);
            log.debug("🚫 ПОСЛЕ УДАЛЕНИЯ AI-ПАТТЕРНОВ: '{}'", truncateForLog(processed));
            
            // Step 2: add human characteristics.
            processed = addHumanCharacteristics(processed, tone);
            log.debug("👤 ПОСЛЕ ДОБАВЛЕНИЯ ЧЕЛОВЕЧЕСКИХ ЧЕРТ: '{}'", truncateForLog(processed));
            
            // Step 3: adjust style for context.
            processed = adjustStyleForContext(processed, context);
            log.debug("🎯 ПОСЛЕ КОРРЕКТИРОВКИ СТИЛЯ: '{}'", truncateForLog(processed));
            
            // Step 4: final polish.
            processed = finalPolish(processed);
            log.debug("✨ ПОСЛЕ ФИНАЛЬНОЙ ПОЛИРОВКИ: '{}'", truncateForLog(processed));
            
            log.info("✅ НАТУРАЛИЗАЦИЯ ЗАВЕРШЕНА: было={} символов, стало={} символов", 
                    rawResponse.length(), processed.length());
            
            return processed;
        });
    }

    private String removeAiPatterns(String text) {
        log.debug("🔍 УДАЛЯЕМ AI-ПАТТЕРНЫ...");
        
        String result = text;
        
        // Remove formal openings.
        result = removePattern(result, "^(Звісно,?|Безумовно,?|Звичайно,?)\\s*", "Начальные формальности");
        
        // Remove AI phrases.
        result = removePattern(result, "як штучний інтелект", "AI самоидентификация");
        result = removePattern(result, "я програма", "Упоминание программы");
        result = removePattern(result, "не можу.*(відчув|почути|бачити)", "AI ограничения");
        
        // Remove excessive politeness.
        result = removePattern(result, "дякую за запитання", "Чрезмерная вежливость");
        result = removePattern(result, "сподіваюся.*допомог", "Формальные надежды");
        
        // Remove rigid structure markers.
        result = removePattern(result, "по-перше,?\\s*", "Нумерация пунктов");
        result = removePattern(result, "по-друге,?\\s*", "Нумерация пунктов");
        result = removePattern(result, "по-третє,?\\s*", "Нумерация пунктов");
        
        // Strip markdown.
        result = result.replaceAll("\\*\\*([^*]+)\\*\\*", "$1"); // **text** -> text
        result = text.replaceAll("###\\s*", ""); // ### headers
        result = text.replaceAll("---+", ""); // horizontal rules
        
        return result.trim();
    }

    private String removePattern(String text, String pattern, String description) {
        String result = text.replaceAll(pattern, "");
        if (!result.equals(text)) {
            log.trace("  ❌ Убрано: {}", description);
        }
        return result;
    }

    private String addHumanCharacteristics(String text, ResponseTone tone) {
        return text;
    }

    private String adjustStyleForContext(String text, ConversationContext context) {
        log.debug("🎯 КОРРЕКТИРУЕМ ПОД КОНТЕКСТ...");
        
        // If chat is active, keep the reply shorter.
        if (context.activity().messagesPerMinute() > 3.0) {
            text = shortenForActiveChat(text);
            log.trace("  ⚡ Сокращено для активного чата");
        }
        
        // If there are many participants, avoid overly personal tone.
        if (context.activity().activeParticipants() > 5) {
            text = makeMoreGeneral(text);
            log.trace("  👥 Сделано более общим для большой группы");
        }
        
        return text;
    }

    private String shortenForActiveChat(String text) {
        // Drop extra sentences and keep the core idea.
        String[] sentences = text.split("\\. ");
        if (sentences.length > 2) {
            return sentences[0] + ".";
        }
        return text;
    }

    private String makeMoreGeneral(String text) {
        // Remove overly personal address.
        text = text.replace("ти ", "");
        text = text.replace("тебе ", "");
        text = text.replace("твій ", "");
        
        return text;
    }

    private String finalPolish(String text) {
        log.debug("✨ ФИНАЛЬНАЯ ПОЛИРОВКА...");
        text = stripEmojis(text);
        text = neutralizeLaughs(text);
        text = neutralizeQuestions(text);
        text = neutralizeExclamations(text);

        // Remove double spaces.
        text = text.replaceAll("\\s+", " ");
        
        // Remove spaces before punctuation.
        text = text.replaceAll("\\s+([.!?,:;])", "$1");
        
        // Collapse multiple dots.
        text = text.replaceAll("\\.{2,}", ".");
        
        // Remove empty parentheses.
        text = text.replaceAll("\\(\\s*\\)", "");
        
        // Remove dangling conjunctions at the end.
        text = text.replaceAll("\\s+(і|та|або|але)\\s*[.!?]*$", ".");

        return text.trim();
    }

    private String stripEmojis(String text) {
        return EMOJI_PATTERN.matcher(text).replaceAll("");
    }

    private String neutralizeLaughs(String text) {
        return LAUGH_PATTERN.matcher(text).replaceFirst("");
    }

    private String neutralizeQuestions(String text) {
        String sanitized = text.replace('?', '.');
        return sanitized.replaceAll("\\.{2,}", ".");
    }

    private String neutralizeExclamations(String text) {
        String sanitized = text.replace('!', '.');
        return sanitized.replaceAll("\\.{2,}", ".");
    }

    private String truncateForLog(String content) {
        if (content == null) return "null";
        return content.length() > 80 ? content.substring(0, 80) + "..." : content;
    }
}
