package io.github.sekator778.personastandin.service.orchestration;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Orchestrator configuration: extension point to avoid extra @Service helpers.
 */
@Configuration
public class OrchestratorConfig {

    @Bean
    @ConditionalOnMissingBean
    public ResponsePostProcessor responsePostProcessor() {
        return new ResponsePostProcessor();
    }
}
