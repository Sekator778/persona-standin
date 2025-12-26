package io.github.sekator778.personastandin.service.search;

import io.github.sekator778.personastandin.domain.SearchProvider;
import io.github.sekator778.personastandin.dto.SearchResponseDto;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Service interface for managing different search providers
 */
public interface SearchProviderService {
    
    /**
     * Performs search using the specified provider
     * 
     * @param query The search query
     * @param provider The search provider to use
     * @param maxResults Maximum number of results to return
     * @return Mono containing list of search results
     */
    Mono<List<SearchResponseDto.SearchItemDto>> search(String query, SearchProvider provider, Integer maxResults);
    
    /**
     * Checks if the specified provider is available and configured
     * 
     * @param provider The search provider to check
     * @return true if provider is available
     */
    boolean isProviderAvailable(SearchProvider provider);
    
    /**
     * Gets the health status of all configured providers
     * 
     * @return Map of provider health status
     */
    Mono<java.util.Map<SearchProvider, Boolean>> getProviderHealthStatus();
}