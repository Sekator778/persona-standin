package io.github.sekator778.personastandin.config;

import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.listener.ContainerProperties;

@Configuration
public class KafkaConsumerConfig {

    /**
     * Overrides the default ConcurrentKafkaListenerContainerFactory bean
     * to enable manual acknowledgments (AckMode.MANUAL).
     * This allows @KafkaListener methods to receive Acknowledgment
     * and control when a message is considered processed.
     */
    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, String> kafkaListenerContainerFactory(
            ConsumerFactory<String, String> consumerFactory) {
        
        ConcurrentKafkaListenerContainerFactory<String, String> factory = new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(consumerFactory);

        // --- MAIN CHANGE ---
        // Enable manual acknowledgment mode.
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.MANUAL);
        
        // Add other settings here if needed.
        // For example, set an error handler:
        // factory.setCommonErrorHandler(new DefaultErrorHandler());

        return factory;
    }
    
    // This bean is usually created automatically; define it explicitly for clarity.
    // It uses settings from application.yml (bootstrap-servers, etc.).
    @Bean
    public ConsumerFactory<String, String> consumerFactory(KafkaProperties properties) {
        return new DefaultKafkaConsumerFactory<>(properties.buildConsumerProperties(null));
    }
}
