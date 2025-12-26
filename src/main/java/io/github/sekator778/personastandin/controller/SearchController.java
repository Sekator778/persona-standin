package io.github.sekator778.personastandin.controller;

import io.github.sekator778.personastandin.config.ConditionalOnHttpEnabled;
import io.github.sekator778.personastandin.dto.*;
import io.github.sekator778.personastandin.service.search.SearchConfigurationService;
import io.github.sekator778.personastandin.service.search.SearchService;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * REST API controller for search functionality management
 */
@RestController
@ConditionalOnHttpEnabled
@RequestMapping("/api/v1/search")
public class SearchController {
    
    private static final Logger uiLog = LoggerFactory.getLogger("frontend.ui");
    private static final Logger log = LoggerFactory.getLogger(SearchController.class);
    
    private final SearchService searchService;
    private final SearchConfigurationService searchConfigurationService;
    
    public SearchController(SearchService searchService, 
                           SearchConfigurationService searchConfigurationService) {
        this.searchService = searchService;
        this.searchConfigurationService = searchConfigurationService;
    }
    
    // Search Operations
    
    @PostMapping("/query")
    public Mono<ResponseEntity<SearchResponseDto>> performSearch(
            @Valid @RequestBody SearchRequestDto request) {
        
        log.info("Search request received: query='{}', chatId={}", request.getQuery(), request.getChatId());
        
        return searchService.search(request)
                .map(response -> {
                    log.info("Search completed: query='{}', results={}, fromCache={}", 
                            request.getQuery(), 
                            response.getResults() != null ? response.getResults().size() : 0,
                            response.isFromCache());
                    return ResponseEntity.ok(response);
                })
                .onErrorResume(IllegalArgumentException.class, e -> {
                    log.warn("Invalid search request: {}", e.getMessage());
                    return Mono.just(ResponseEntity.badRequest().build());
                })
                .onErrorResume(e -> {
                    log.error("Search service error", e);
                    return Mono.just(ResponseEntity.internalServerError().build());
                });
    }
    
    @GetMapping("/chat/{chatId}/should-search")
    public Mono<ResponseEntity<Map<String, Object>>> shouldPerformSearch(
            @PathVariable Long chatId,
            @RequestParam String content) {
        
        return searchService.shouldPerformSearch(content, chatId)
                .flatMap(shouldSearch -> {
                    if (shouldSearch) {
                        return searchService.extractSearchQuery(content, chatId)
                                .map(query -> {
                                    Map<String, Object> result = new HashMap<>();
                                    result.put("shouldSearch", shouldSearch);
                                    result.put("extractedQuery", query != null ? query : "");
                                    result.put("chatId", chatId);
                                    return result;
                                });
                    } else {
                        Map<String, Object> result = new HashMap<>();
                        result.put("shouldSearch", shouldSearch);
                        result.put("extractedQuery", "");
                        result.put("chatId", chatId);
                        return Mono.just(result);
                    }
                })
                .map(result -> ResponseEntity.ok(result))
                .onErrorReturn(ResponseEntity.badRequest().build());
    }
    
    @GetMapping("/chat/{chatId}/quota")
    public Mono<ResponseEntity<Map<String, Integer>>> getSearchQuota(
            @PathVariable Long chatId) {
        
        return searchService.getRemainingSearchQuota(chatId)
                .map(quota -> ResponseEntity.ok(Map.of("remainingQuota", quota)))
                .onErrorReturn(ResponseEntity.notFound().build());
    }
    
    @GetMapping("/statistics")
    public Mono<ResponseEntity<SearchStatsDto>> getSearchStatistics() {
        return searchService.getSearchStatistics()
                .map(ResponseEntity::ok)
                .onErrorReturn(ResponseEntity.internalServerError().build());
    }
    
    @DeleteMapping("/cache/expired")
    public Mono<ResponseEntity<Map<String, Integer>>> clearExpiredCache() {
        return searchService.clearExpiredCache()
                .map(deletedCount -> ResponseEntity.ok(Map.of("deletedEntries", deletedCount)))
                .onErrorReturn(ResponseEntity.internalServerError().build());
    }
    
    // Configuration Management
    
    @GetMapping("/config/{chatId}")
    public Mono<ResponseEntity<SearchConfigDto>> getSearchConfig(
            @PathVariable Long chatId) {
        uiLog.info("UI:getSearchConfig chatId={}", chatId);
        
        return searchConfigurationService.getSearchConfig(chatId)
                .map(ResponseEntity::ok)
                .onErrorReturn(ResponseEntity.notFound().build());
    }
    
    @PostMapping("/config")
    public Mono<ResponseEntity<SearchConfigDto>> saveSearchConfig(
            @Valid @RequestBody SearchConfigDto config) {
        
        uiLog.info("UI:saveSearchConfig chatId={} enabled={} autoSearch={} provider={}",
                config.getChatId(), config.isSearchEnabled(), config.isAutoSearchEnabled(), config.getSearchProvider());
        log.info("Saving search configuration for chat {}: enabled={}, autoSearch={}", 
                config.getChatId(), config.isSearchEnabled(), config.isAutoSearchEnabled());
        
        return searchConfigurationService.saveSearchConfig(config)
                .map(saved -> {
                    log.info("Search configuration saved for chat {}", saved.getChatId());
                    return ResponseEntity.ok(saved);
                })
                .onErrorResume(IllegalArgumentException.class, e -> {
                    log.warn("Invalid search configuration: {}", e.getMessage());
                    return Mono.just(ResponseEntity.badRequest().build());
                })
                .onErrorReturn(ResponseEntity.internalServerError().build());
    }
    
    @PutMapping("/config/{chatId}")
    public Mono<ResponseEntity<SearchConfigDto>> updateSearchConfig(
            @PathVariable Long chatId,
            @RequestBody SearchConfigDto updates) {
        uiLog.info("UI:updateSearchConfig chatId={} enabled={} autoSearch={} provider={}",
                chatId, updates.isSearchEnabled(), updates.isAutoSearchEnabled(), updates.getSearchProvider());
        
        return searchConfigurationService.updateSearchConfig(chatId, updates)
                .map(ResponseEntity::ok)
                .onErrorResume(IllegalArgumentException.class, e -> {
                    log.warn("Invalid search configuration update: {}", e.getMessage());
                    return Mono.just(ResponseEntity.badRequest().build());
                })
                .onErrorReturn(ResponseEntity.internalServerError().build());
    }
    
    @DeleteMapping("/config/{chatId}")
    public Mono<ResponseEntity<Void>> deleteSearchConfig(
            @PathVariable Long chatId) {
        
        return searchConfigurationService.deleteSearchConfig(chatId)
                .then(Mono.just(ResponseEntity.noContent().<Void>build()))
                .onErrorReturn(ResponseEntity.notFound().build());
    }
    
    @PutMapping("/config/{chatId}/enabled")
    public Mono<ResponseEntity<SearchConfigDto>> setSearchEnabled(
            @PathVariable Long chatId,
            @RequestParam boolean enabled) {
        
        return searchConfigurationService.setSearchEnabled(chatId, enabled)
                .map(ResponseEntity::ok)
                .onErrorReturn(ResponseEntity.internalServerError().build());
    }
    
    @PutMapping("/config/{chatId}/auto-search")
    public Mono<ResponseEntity<SearchConfigDto>> setAutoSearchEnabled(
            @PathVariable Long chatId,
            @RequestParam boolean enabled) {
        
        return searchConfigurationService.setAutoSearchEnabled(chatId, enabled)
                .map(ResponseEntity::ok)
                .onErrorReturn(ResponseEntity.internalServerError().build());
    }
    
    @PutMapping("/config/{chatId}/triggers")
    public Mono<ResponseEntity<SearchConfigDto>> updateSearchTriggers(
            @PathVariable Long chatId,
            @RequestBody List<String> triggers) {
        
        return searchConfigurationService.updateSearchTriggers(chatId, triggers)
                .map(ResponseEntity::ok)
                .onErrorReturn(ResponseEntity.internalServerError().build());
    }
    
    @GetMapping("/config/all/enabled")
    public Mono<ResponseEntity<List<SearchConfigDto>>> getAllEnabledConfigurations() {
        return searchConfigurationService.getAllEnabledConfigurations()
                .map(ResponseEntity::ok)
                .onErrorReturn(ResponseEntity.internalServerError().build());
    }
    
    @GetMapping("/config/statistics")
    public Mono<ResponseEntity<SearchConfigStatsDto>> getConfigurationStatistics() {
        return searchConfigurationService.getConfigurationStatistics()
                .map(ResponseEntity::ok)
                .onErrorReturn(ResponseEntity.internalServerError().build());
    }
}
