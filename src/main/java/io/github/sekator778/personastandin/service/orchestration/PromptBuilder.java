package io.github.sekator778.personastandin.service.orchestration;

import io.github.sekator778.personastandin.domain.ChatConfig;
import io.github.sekator778.personastandin.domain.LlmParameters;
import io.github.sekator778.personastandin.domain.RateLimits;
import io.github.sekator778.personastandin.domain.ResponseFormat;
import io.github.sekator778.personastandin.domain.ResponseStyle;
import io.github.sekator778.personastandin.domain.ResponseTemplate;
import io.github.sekator778.personastandin.domain.ResponseTone;
import io.github.sekator778.personastandin.domain.User;
import io.github.sekator778.personastandin.domain.PendingResponse;
import io.github.sekator778.personastandin.service.UserService;
import io.github.sekator778.personastandin.service.humanization.PersonaService;
import io.github.sekator778.personastandin.service.llm.conversation.LlmSpeakerContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * Builds the final system prompt for the LLM:
 * persona + behavior template (currently ResponseTemplate) + language/style + base prompt.
 * Additional behavior templates and user preferences can be added later.
 */
@Component
public class PromptBuilder {

    private static final Logger log = LoggerFactory.getLogger(PromptBuilder.class);

    private final PersonaService personaService;
    private final UserService userService;

    public PromptBuilder(PersonaService personaService,
                         UserService userService) {
        this.personaService = personaService;
        this.userService = userService;
    }

    /**
     * Builds the system prompt: persona + template style/tone + user preferences (if any).
     */
    public String buildEnhancedPrompt(ResponseTemplate template, ChatConfig chatConfig, String fallbackPrompt, String fallbackLanguage, User user) {
        return buildEnhancedPrompt(template, chatConfig, fallbackPrompt, fallbackLanguage, user, null);
    }

    public String buildEnhancedPrompt(ResponseTemplate template,
                                      ChatConfig chatConfig,
                                      String fallbackPrompt,
                                      String fallbackLanguage,
                                      User user,
                                      LlmSpeakerContext speakerContext) {
        return buildEnhancedPrompt(template, chatConfig, fallbackPrompt, fallbackLanguage, user, speakerContext, null, null);
    }

    public String buildEnhancedPrompt(ResponseTemplate template,
                                      ChatConfig chatConfig,
                                      String fallbackPrompt,
                                      String fallbackLanguage,
                                      User user,
                                      LlmSpeakerContext speakerContext,
                                      List<PendingResponse> pendingResponses) {
        return buildEnhancedPrompt(template, chatConfig, fallbackPrompt, fallbackLanguage, user, speakerContext, pendingResponses, null);
    }

    public String buildEnhancedPrompt(ResponseTemplate template,
                                      ChatConfig chatConfig,
                                      RateLimits rateLimits,
                                      String fallbackPrompt,
                                      String fallbackLanguage,
                                      User user,
                                      LlmSpeakerContext speakerContext,
                                      List<PendingResponse> pendingResponses) {
        return buildEnhancedPrompt(template, chatConfig, rateLimits, null, fallbackPrompt, fallbackLanguage, user, speakerContext, pendingResponses);
    }

    public String buildEnhancedPrompt(ResponseTemplate template,
                                      ChatConfig chatConfig,
                                      RateLimits rateLimits,
                                      LlmParameters llmParameters,
                                      String fallbackPrompt,
                                      String fallbackLanguage,
                                      User user,
                                      LlmSpeakerContext speakerContext,
                                      List<PendingResponse> pendingResponses) {
        StringBuilder builder = new StringBuilder();
        String basePrompt = Optional.ofNullable(chatConfig)
                .map(ChatConfig::getPromptTemplate)
                .filter(p -> p != null && !p.isBlank())
                .orElse(fallbackPrompt);
        String languageHint = Optional.ofNullable(chatConfig)
                .map(ChatConfig::getLanguage)
                .filter(lang -> !lang.isBlank())
                .orElse(fallbackLanguage);

        String personaBlock = personaService.buildPersonaSystemPrompt(
                null,
                languageHint,
                speakerContext != null ? speakerContext.botInstanceId() : null
        );
        String userPersonalization = user != null ? userService.buildPersonalizedPrompt(user, "") : "";

        String responseStyle = template != null && template.getResponseStyle() != null ? template.getResponseStyle().getDescription() : null;
        String responseTone = template != null && template.getResponseTone() != null ? template.getResponseTone().getDescription() : null;
        Integer responseMaxLen = template != null ? template.getMaxResponseLength() : null;
        ResponseFormat responseFormat = Optional.ofNullable(llmParameters)
                .map(LlmParameters::getResponseFormat)
                .orElse(ResponseFormat.TEXT);

        // Build structured JSON for system-content.
        builder.append("{\n")
                .append("  \"persona\": {\n")
                .append("    \"description\": \"").append(escapeJson(personaBlock)).append("\"\n")
                .append("  },\n")
                .append("  \"chat_config\": {\n")
                .append("    \"chat_config_id\": ").append(chatConfig != null ? chatConfig.getId() : null).append(",\n")
                .append("    \"channel_chat_id\": ").append(chatConfig != null ? chatConfig.getChannelId() : null).append(",\n")
                .append("    \"language\": \"").append(escapeJson(Optional.ofNullable(languageHint).orElse("auto"))).append("\",\n")
                .append("    \"context_window_size\": ").append(chatConfig != null ? chatConfig.getContextWindowSize() : null).append(",\n")
                .append("    \"max_tokens\": ").append(chatConfig != null ? chatConfig.getMaxTokens() : null).append(",\n")
                .append("    \"temperature\": ").append(chatConfig != null ? chatConfig.getTemperature() : null).append(",\n")
                .append("    \"prompt_template\": \"").append(escapeJson(Optional.ofNullable(basePrompt).orElse(""))).append("\",\n")
                .append("    \"enabled\": ").append(chatConfig != null && chatConfig.isEnabled()).append(",\n")
                .append("    \"multi_stage_enabled\": ").append(chatConfig != null && chatConfig.isMultiStageEnabled()).append(",\n")
                .append("    \"sync_enabled\": ").append(chatConfig != null && chatConfig.isSyncEnabled()).append(",\n")
                .append("    \"auto_sync_enabled\": ").append(chatConfig != null && Boolean.TRUE.equals(chatConfig.getAutoSyncEnabled())).append(",\n")
                .append("    \"respond_to_forwarded_bot_messages\": ").append(chatConfig != null && chatConfig.isRespondToForwardedBotMessages()).append(",\n")
                .append("    \"wait_for_human_replies_count\": ").append(chatConfig != null ? chatConfig.getWaitForHumanRepliesCount() : null).append(",\n")
                .append("    \"pending_response_delay_seconds\": ").append(rateLimits != null ? rateLimits.getPendingResponseDelaySeconds() : null).append(",\n")
                .append("    \"default_sync_depth_days\": ").append(chatConfig != null ? chatConfig.getDefaultSyncDepthDays() : null).append(",\n")
                .append("    \"primary_channel_id\": ").append(chatConfig != null ? chatConfig.getPrimaryChannelId() : null).append("\n")
                .append("  },\n")
                .append(llmParametersJson(llmParameters))
                .append("  \"response_template\": {\n")
                .append("    \"style\": \"").append(escapeJson(Optional.ofNullable(responseStyle).orElse("ADAPTIVE"))).append("\",\n")
                .append("    \"tone\": \"").append(escapeJson(Optional.ofNullable(responseTone).orElse("NEUTRAL"))).append("\",\n")
                .append("    \"max_length\": ").append(responseMaxLen).append("\n")
                .append("  },\n")
                .append("  \"response_rules\": [\n")
                .append("    \"Always answer in language: ").append(escapeJson(Optional.ofNullable(languageHint).orElse("auto"))).append("\",\n")
                .append("    \"Do not switch language even if asked in another language.\",\n")
                .append("    \"Keep answers natural, concise if style is CONCISE, otherwise follow style/tone.\",\n")
                .append("    \"Response format: ").append(escapeJson(responseFormat.name())).append(". If JSON, output ONLY valid JSON without Markdown.\"\n")
                .append("  ],\n")
                .append(speakerContextJson(speakerContext))
                .append(pendingResponsesJson(pendingResponses))
                .append("  \"user_personalization\": \"").append(escapeJson(userPersonalization)).append("\"\n")
                .append("}");

        String prompt = builder.toString();
        if (log.isDebugEnabled()) {
            log.debug(
                    "[PromptBuilder] system prompt built (len={}, chatConfigId={}, templateId={}, lang={}, userPresent={})",
                    prompt.length(),
                    chatConfig != null ? chatConfig.getId() : null,
                    template != null ? template.getId() : null,
                    languageHint,
                    user != null
            );
        }
        return prompt;
    }

    private String llmParametersJson(LlmParameters parameters) {
        if (parameters == null) {
            return "  \"llm_parameters\": null,\n";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("  \"llm_parameters\": {\n");
        sb.append("    \"model_name\": \"").append(escapeJson(Optional.ofNullable(parameters.getModelName()).orElse(""))).append("\",\n");
        sb.append("    \"temperature\": ").append(parameters.getTemperature()).append(",\n");
        sb.append("    \"max_tokens\": ").append(parameters.getMaxTokens()).append(",\n");
        sb.append("    \"top_p\": ").append(parameters.getTopP()).append(",\n");
        sb.append("    \"frequency_penalty\": ").append(parameters.getFrequencyPenalty()).append(",\n");
        sb.append("    \"presence_penalty\": ").append(parameters.getPresencePenalty()).append(",\n");
        sb.append("    \"response_format\": \"").append(escapeJson(Optional.ofNullable(parameters.getResponseFormat()).map(Enum::name).orElse("TEXT"))).append("\",\n");
        sb.append("    \"system_prompt\": \"").append(escapeJson(Optional.ofNullable(parameters.getSystemPrompt()).orElse(""))).append("\",\n");
        sb.append("    \"custom_instructions\": \"").append(escapeJson(Optional.ofNullable(parameters.getCustomInstructions()).orElse(""))).append("\"\n");
        sb.append("  },\n");
        return sb.toString();
    }

    /**
     * Backward-compatible overload without ChatConfig.
     */
    public String buildEnhancedPrompt(ResponseTemplate template, String basePrompt, String languageHint, User user) {
        return buildEnhancedPrompt(template, null, basePrompt, languageHint, user);
    }

    private String buildEnhancedPrompt(ResponseTemplate template,
                                       ChatConfig chatConfig,
                                       String fallbackPrompt,
                                       String fallbackLanguage,
                                       User user,
                                       LlmSpeakerContext speakerContext,
                                       List<PendingResponse> pendingResponses,
                                       RateLimits rateLimits) {
        return buildEnhancedPrompt(template, chatConfig, rateLimits, fallbackPrompt, fallbackLanguage, user, speakerContext, pendingResponses);
    }

    private String speakerContextJson(LlmSpeakerContext speakerContext) {
        if (speakerContext == null) {
            return "";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("  \"conversation_speakers\": {\n");
        sb.append("    \"bot_instance_id\": \"").append(escapeJson(speakerContext.botInstanceId())).append("\",\n");
        sb.append("    \"self\": {\n");
        sb.append("      \"label\": \"ME\",\n");
        sb.append("      \"telegram_user_id\": ").append(speakerContext.selfTelegramUserId()).append("\n");
        sb.append("    },\n");
        sb.append("    \"participants\": [\n");
        if (speakerContext.participants() != null && !speakerContext.participants().isEmpty()) {
            for (int i = 0; i < speakerContext.participants().size(); i++) {
                LlmSpeakerContext.Participant p = speakerContext.participants().get(i);
                sb.append("      {");
                sb.append("\"label\": \"").append(escapeJson(p.label())).append("\", ");
                sb.append("\"sender_id\": ").append(p.senderId());
                if (p.username() != null && !p.username().isBlank()) {
                    sb.append(", \"username\": \"").append(escapeJson(p.username())).append("\"");
                }
                if (p.firstName() != null && !p.firstName().isBlank()) {
                    sb.append(", \"first_name\": \"").append(escapeJson(p.firstName())).append("\"");
                }
                if (p.lastName() != null && !p.lastName().isBlank()) {
                    sb.append(", \"last_name\": \"").append(escapeJson(p.lastName())).append("\"");
                }
                if (p.name() != null && !p.name().isBlank()) {
                    sb.append(", \"name\": \"").append(escapeJson(p.name())).append("\"");
                }
                sb.append("}");
                if (i < speakerContext.participants().size() - 1) {
                    sb.append(",");
                }
                sb.append("\n");
            }
        }
        sb.append("    ],\n");
        sb.append("    \"message_format\": \"Each message in the conversation is prefixed with a speaker label like 'ME:' or 'P1:'. 'ME:' is your own account's past messages. 'P*:' are other chat participants. Reply in plain text and do NOT include any label prefix like 'ME:' or 'P1:'.\"\n");
        sb.append("  },\n");
        return sb.toString();
    }

    private String pendingResponsesJson(List<PendingResponse> pendingResponses) {
        if (pendingResponses == null || pendingResponses.isEmpty()) {
            return "";
        }

        java.util.List<PendingResponse> filtered = pendingResponses.stream()
                .filter(p -> p != null && p.getPreparedResponse() != null && !p.getPreparedResponse().isBlank())
                .toList();
        if (filtered.isEmpty()) {
            return "";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("  \"pending_responses\": {\n");
        sb.append("    \"note\": \"These are draft responses generated earlier and NOT yet sent to the chat. They may be outdated. Do not repeat them verbatim. Use them only to avoid duplication and keep consistency.\",\n");
        sb.append("    \"items\": [\n");
        for (int i = 0; i < filtered.size(); i++) {
            PendingResponse p = filtered.get(i);
            String text = p.getPreparedResponse().strip();
            if (text.length() > 1500) {
                text = text.substring(0, 1500) + " ...[truncated]";
            }
            sb.append("      {");
            sb.append("\"id\": ").append(p.getId());
            sb.append(", \"triggering_message_id\": ").append(p.getTriggeringMessageId());
            sb.append(", \"status\": \"").append(escapeJson(p.getStatus() != null ? p.getStatus().name() : "")).append("\"");
            sb.append(", \"created_at\": \"").append(escapeJson(p.getCreatedAt() != null ? p.getCreatedAt().toString() : "")).append("\"");
            sb.append(", \"eligible_at\": \"").append(escapeJson(p.getEligibleAt() != null ? p.getEligibleAt().toString() : "")).append("\"");
            sb.append(", \"expires_at\": \"").append(escapeJson(p.getExpiresAt() != null ? p.getExpiresAt().toString() : "")).append("\"");
            if (p.getResponseIntent() != null && !p.getResponseIntent().isBlank()) {
                sb.append(", \"intent\": \"").append(escapeJson(p.getResponseIntent())).append("\"");
            }
            if (p.getResponseTone() != null && !p.getResponseTone().isBlank()) {
                sb.append(", \"tone\": \"").append(escapeJson(p.getResponseTone())).append("\"");
            }
            if (p.getResponseLength() != null && !p.getResponseLength().isBlank()) {
                sb.append(", \"length\": \"").append(escapeJson(p.getResponseLength())).append("\"");
            }
            sb.append(", \"text\": \"").append(escapeJson(text)).append("\"");
            sb.append("}");
            if (i < filtered.size() - 1) {
                sb.append(",");
            }
            sb.append("\n");
        }
        sb.append("    ]\n");
        sb.append("  },\n");
        return sb.toString();
    }

    private String escapeJson(String text) {
        if (text == null) return "";
        return text
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r");
    }

    private String preview(String prompt) {
        int limit = 400;
        if (prompt == null) {
            return "";
        }
        return prompt.length() > limit ? prompt.substring(0, limit) + " ...[truncated]" : prompt;
    }
}
