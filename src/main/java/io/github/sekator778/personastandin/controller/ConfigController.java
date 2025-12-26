package io.github.sekator778.personastandin.controller;

import io.github.sekator778.personastandin.config.ConditionalOnHttpEnabled;
import io.github.sekator778.personastandin.dto.*;
import io.github.sekator778.personastandin.service.config.ConfigurationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;


@RestController
@ConditionalOnHttpEnabled
@RequestMapping("/api/admin/config")
public class ConfigController {
    private static final Logger uiLog = LoggerFactory.getLogger("frontend.ui");
    private final ConfigurationService configurationService;

    public ConfigController(ConfigurationService configurationService) {
        this.configurationService = configurationService;
    }

    // ===== COMPREHENSIVE CONFIGURATION ENDPOINTS =====

    @GetMapping("/channels/overview")
    public Flux<ChannelOverviewDto> listChannelsOverview() {
        uiLog.info("UI:listChannelsOverview");
        return configurationService.listChannelOverview();
    }

    @GetMapping("/channels/{channelId}/enhanced")
    public Mono<ResponseEntity<EnhancedChatConfigDto>> getEnhancedConfig(
            @PathVariable Long channelId) {
        uiLog.info("UI:getEnhancedConfig channelId={}", channelId);
        // Using original TDLib channel ID directly - no normalization needed
        return configurationService.getEnhancedConfig(channelId)
                .map(ResponseEntity::ok)
                .defaultIfEmpty(ResponseEntity.notFound().build())
                .onErrorResume(e -> {
                    uiLog.warn("UI:getEnhancedConfig error channelId={}, msg={}", channelId, e.getMessage());
                    return Mono.just(ResponseEntity.notFound().build());
                });
    }

    @PutMapping("/channels/{channelId}/basic")
    public Mono<ResponseEntity<ChatConfigDto>> updateBasicConfig(
            @PathVariable Long channelId,
            @RequestBody ChatConfigUpdateDto updateDto) {
        if (!updateDto.hasUpdates()) {
            return Mono.just(ResponseEntity.badRequest().build());
        }
        // Using original TDLib channel ID directly
        uiLog.info("UI:updateBasicConfig channelId={} enabled={} language={} maxTokens={} temperature={}",
                channelId, updateDto.enabled(), updateDto.language(), updateDto.maxTokens(), updateDto.temperature());
        return configurationService.updateBasicConfig(channelId, updateDto)
                .map(ResponseEntity::ok);
    }

    @PutMapping("/channels/{channelId}/pending-response")
    public Mono<ResponseEntity<PendingResponseConfigDto>> updatePendingResponseConfig(
            @PathVariable Long channelId,
            @RequestBody PendingResponseConfigUpdateDto updateDto) {
        if (!updateDto.hasUpdates()) {
            return Mono.just(ResponseEntity.badRequest().build());
        }
        uiLog.info("UI:updatePendingResponseConfig channelId={} waitForHumanReplies={} delaySeconds={}",
                channelId, updateDto.waitForHumanRepliesCount(), updateDto.pendingResponseDelaySeconds());
        return configurationService.updatePendingResponseConfig(channelId, updateDto)
                .map(ResponseEntity::ok);
    }

    // ===== RESPONSE TEMPLATES ENDPOINTS =====

    @GetMapping("/channels/{channelId}/templates")
    public Flux<ResponseTemplateDto> listResponseTemplates(
            @PathVariable Long channelId) {
        return configurationService.getResponseTemplates(channelId);
    }

    @PostMapping("/channels/{channelId}/templates")
    public Mono<ResponseEntity<ResponseTemplateDto>> createResponseTemplate(
            @PathVariable Long channelId,
            @RequestBody ResponseTemplateDto templateDto) {
        uiLog.info("UI:createResponseTemplate channelId={} name={} default={} active={}",
                channelId, templateDto.templateName(), templateDto.isDefault(), templateDto.active());
        return configurationService.createResponseTemplate(channelId, templateDto)
                .map(ResponseEntity::ok);
    }

    @PutMapping("/templates/{templateId}")
    public Mono<ResponseEntity<ResponseTemplateDto>> updateResponseTemplate(
            @PathVariable Long templateId,
            @RequestBody ResponseTemplateDto templateDto) {
        uiLog.info("UI:updateResponseTemplate templateId={} default={} active={}",
                templateId, templateDto.isDefault(), templateDto.active());
        return configurationService.updateResponseTemplate(templateId, templateDto)
                .map(ResponseEntity::ok)
                .defaultIfEmpty(ResponseEntity.notFound().build());
    }

    @DeleteMapping("/templates/{templateId}")
    public Mono<ResponseEntity<Void>> deleteResponseTemplate(
            @PathVariable Long templateId) {
        uiLog.info("UI:deleteResponseTemplate templateId={}", templateId);
        return configurationService.deleteResponseTemplate(templateId)
                .then(Mono.just(ResponseEntity.ok().<Void>build()));
    }

    @PostMapping("/templates/{templateId}/set-default")
    public Mono<ResponseEntity<ResponseTemplateDto>> setDefaultTemplate(
            @PathVariable Long templateId) {
        uiLog.info("UI:setDefaultTemplate templateId={}", templateId);
        return configurationService.setDefaultTemplate(templateId)
                .map(ResponseEntity::ok)
                .defaultIfEmpty(ResponseEntity.notFound().build());
    }

    // ===== TRIGGER CONDITIONS ENDPOINTS =====

    @GetMapping("/channels/{channelId}/triggers")
    public Flux<TriggerConditionDto> listTriggerConditions(
            @PathVariable Long channelId) {
        return configurationService.getTriggerConditions(canonical(channelId));
    }

    @PostMapping("/channels/{channelId}/triggers")
    public Mono<ResponseEntity<TriggerConditionDto>> createTriggerCondition(
            @PathVariable Long channelId,
            @RequestBody TriggerConditionDto conditionDto) {
        uiLog.info("UI:createTriggerCondition channelId={} name={} type={} active={}",
                channelId, conditionDto.conditionName(), conditionDto.triggerType(), conditionDto.active());
        return configurationService.createTriggerCondition(canonical(channelId), conditionDto)
                .map(ResponseEntity::ok);
    }

    @PutMapping("/triggers/{triggerId}")
    public Mono<ResponseEntity<TriggerConditionDto>> updateTriggerCondition(
            @PathVariable Long triggerId,
            @RequestBody TriggerConditionDto conditionDto) {
        uiLog.info("UI:updateTriggerCondition triggerId={} name={} type={} active={}",
                triggerId, conditionDto.conditionName(), conditionDto.triggerType(), conditionDto.active());
        return configurationService.updateTriggerCondition(triggerId, conditionDto)
                .map(ResponseEntity::ok)
                .defaultIfEmpty(ResponseEntity.notFound().build());
    }

    @DeleteMapping("/triggers/{triggerId}")
    public Mono<ResponseEntity<Void>> deleteTriggerCondition(
            @PathVariable Long triggerId) {
        uiLog.info("UI:deleteTriggerCondition triggerId={}", triggerId);
        return configurationService.deleteTriggerCondition(triggerId)
                .then(Mono.just(ResponseEntity.ok().<Void>build()));
    }

    @PostMapping("/triggers/{triggerId}/toggle")
    public Mono<ResponseEntity<TriggerConditionDto>> toggleTriggerCondition(
            @PathVariable Long triggerId) {
        uiLog.info("UI:toggleTriggerCondition triggerId={}", triggerId);
        return configurationService.toggleTriggerCondition(triggerId)
                .map(ResponseEntity::ok)
                .defaultIfEmpty(ResponseEntity.notFound().build());
    }

    // ===== CONTEXT SETTINGS ENDPOINTS =====

    @GetMapping("/channels/{channelId}/context")
    public Mono<ResponseEntity<ContextSettingsDto>> getContextSettings(
            @PathVariable Long channelId) {
        return configurationService.getContextSettings(canonical(channelId))
                .map(ResponseEntity::ok)
                .defaultIfEmpty(ResponseEntity.notFound().build());
    }

    @PutMapping("/channels/{channelId}/context")
    public Mono<ResponseEntity<ContextSettingsDto>> updateContextSettings(
            @PathVariable Long channelId,
            @RequestBody ContextSettingsDto settingsDto) {
        uiLog.info("UI:updateContextSettings channelId={} historyMessages={} historyHours={}",
                channelId, settingsDto.historyMessageCount(), settingsDto.historyTimeWindowHours());
        return configurationService.updateContextSettings(canonical(channelId), settingsDto)
                .map(ResponseEntity::ok);
    }

    // ===== LLM PARAMETERS ENDPOINTS =====

    @GetMapping("/channels/{channelId}/llm-params")
    public Mono<ResponseEntity<LlmParametersDto>> getLlmParameters(
            @PathVariable Long channelId) {
        return configurationService.getLlmParameters(canonical(channelId))
                .map(ResponseEntity::ok)
                .defaultIfEmpty(ResponseEntity.notFound().build());
    }

    @PutMapping("/channels/{channelId}/llm-params")
    public Mono<ResponseEntity<LlmParametersDto>> updateLlmParameters(
            @PathVariable Long channelId,
            @RequestBody LlmParametersDto paramsDto) {
        uiLog.info("UI:updateLlmParameters channelId={} model={} temperature={} maxTokens={}",
                channelId, paramsDto.modelName(), paramsDto.temperature(), paramsDto.maxTokens());
        return configurationService.updateLlmParameters(canonical(channelId), paramsDto)
                .map(ResponseEntity::ok);
    }

    // ===== RATE LIMITS ENDPOINTS =====

    @GetMapping("/channels/{channelId}/rate-limits")
    public Mono<ResponseEntity<RateLimitsDto>> getRateLimits(
            @PathVariable Long channelId) {
        return configurationService.getRateLimits(canonical(channelId))
                .map(ResponseEntity::ok)
                .defaultIfEmpty(ResponseEntity.notFound().build());
    }

    @PutMapping("/channels/{channelId}/rate-limits")
    public Mono<ResponseEntity<RateLimitsDto>> updateRateLimits(
            @PathVariable Long channelId,
            @RequestBody RateLimitsDto limitsDto) {
        uiLog.info("UI:updateRateLimits channelId={} perHour={} perDay={} tokensPerDay={}",
                channelId, limitsDto.maxMessagesPerHour(), limitsDto.maxMessagesPerDay(), limitsDto.maxTokensPerDay());
        return configurationService.updateRateLimits(canonical(channelId), limitsDto)
                .map(ResponseEntity::ok);
    }

    @PostMapping("/channels/{channelId}/rate-limits/reset")
    public Mono<ResponseEntity<Void>> resetRateLimits(
            @PathVariable Long channelId) {
        uiLog.info("UI:resetRateLimits channelId={}", channelId);
        return configurationService.resetRateLimits(canonical(channelId))
                .then(Mono.just(ResponseEntity.ok().<Void>build()));
    }

    // ===== TOPIC RESTRICTIONS ENDPOINTS =====

    @GetMapping("/channels/{channelId}/restrictions")
    public Flux<TopicRestrictionDto> listTopicRestrictions(
            @PathVariable Long channelId) {
        return configurationService.getTopicRestrictions(channelId);
    }

    @PostMapping("/channels/{channelId}/restrictions")
    public Mono<ResponseEntity<TopicRestrictionDto>> createTopicRestriction(
            @PathVariable Long channelId,
            @RequestBody TopicRestrictionDto restrictionDto) {
        uiLog.info("UI:createTopicRestriction channelId={} name={} type={} action={} active={}",
                channelId, restrictionDto.restrictionName(), restrictionDto.restrictionType(), restrictionDto.actionType(), restrictionDto.active());
        return configurationService.createTopicRestriction(canonical(channelId), restrictionDto)
                .map(ResponseEntity::ok);
    }

    @PutMapping("/restrictions/{restrictionId}")
    public Mono<ResponseEntity<TopicRestrictionDto>> updateTopicRestriction(
            @PathVariable Long restrictionId,
            @RequestBody TopicRestrictionDto restrictionDto) {
        uiLog.info("UI:updateTopicRestriction restrictionId={} name={} type={} action={} active={}",
                restrictionId, restrictionDto.restrictionName(), restrictionDto.restrictionType(), restrictionDto.actionType(), restrictionDto.active());
        return configurationService.updateTopicRestriction(restrictionId, restrictionDto)
                .map(ResponseEntity::ok)
                .defaultIfEmpty(ResponseEntity.notFound().build());
    }

    @DeleteMapping("/restrictions/{restrictionId}")
    public Mono<ResponseEntity<Void>> deleteTopicRestriction(
            @PathVariable Long restrictionId) {
        uiLog.info("UI:deleteTopicRestriction restrictionId={}", restrictionId);
        return configurationService.deleteTopicRestriction(restrictionId)
                .then(Mono.just(ResponseEntity.ok().<Void>build()));
    }

    @PostMapping("/restrictions/{restrictionId}/toggle")
    public Mono<ResponseEntity<TopicRestrictionDto>> toggleTopicRestriction(
            @PathVariable Long restrictionId) {
        uiLog.info("UI:toggleTopicRestriction restrictionId={}", restrictionId);
        return configurationService.toggleTopicRestriction(restrictionId)
                .map(ResponseEntity::ok)
                .defaultIfEmpty(ResponseEntity.notFound().build());
    }

    // ===== BULK OPERATIONS ENDPOINTS =====

    @PostMapping("/channels/{channelId}/copy-from/{sourceChannelId}")
    public Mono<ResponseEntity<EnhancedChatConfigDto>> copyConfiguration(
            @PathVariable Long channelId,
            @PathVariable Long sourceChannelId) {
        return configurationService.copyConfiguration(canonical(sourceChannelId), canonical(channelId))
                .map(ResponseEntity::ok)
                .defaultIfEmpty(ResponseEntity.badRequest().build());
    }

    @PostMapping("/channels/{channelId}/reset-to-defaults")
    public Mono<ResponseEntity<EnhancedChatConfigDto>> resetToDefaults(
            @PathVariable Long channelId) {
        return configurationService.resetToDefaults(canonical(channelId))
                .map(ResponseEntity::ok);
    }

    @GetMapping("/channels/{channelId}/export")
    public Mono<ResponseEntity<EnhancedChatConfigDto>> exportConfiguration(
            @PathVariable Long channelId) {
        return configurationService.getEnhancedConfig(canonical(channelId))
                .map(ResponseEntity::ok)
                .defaultIfEmpty(ResponseEntity.notFound().build());
    }

    @PostMapping("/channels/{channelId}/import")
    public Mono<ResponseEntity<EnhancedChatConfigDto>> importConfiguration(
            @PathVariable Long channelId,
            @RequestBody EnhancedChatConfigDto configDto) {
        return configurationService.importConfiguration(canonical(channelId), configDto)
                .map(ResponseEntity::ok)
                .defaultIfEmpty(ResponseEntity.badRequest().build());
    }

    // Using original TDLib channel IDs directly - no normalization needed
    private Long canonical(Long channelId) {
        return channelId;
    }
}
