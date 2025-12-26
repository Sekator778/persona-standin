package io.github.sekator778.personastandin.config;

import io.github.sekator778.personastandin.service.TelegramClientManager;
import io.github.sekator778.personastandin.telegram.TelegramClientFacade;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * Exposes a primary TelegramClientFacade bean for legacy consumers that expect a single client.
 * Uses the first available client from TelegramClientManager.
 */
@Configuration
public class TelegramClientConfig {

    private static final Logger log = LoggerFactory.getLogger(TelegramClientConfig.class);

    @Bean
    @Primary
    public TelegramClientFacade primaryTelegramClientFacade(TelegramClientManager manager,
                                                            BotInstanceProvider botInstanceProvider) {
        TelegramClientFacade client = manager.getAnyClient();
        if (client == null) {
            throw new IllegalStateException("No telegram clients initialized; check telegram.accounts configuration.");
        }
        log.info("Primary Telegram client bean exposed (primaryInstanceId={})", botInstanceProvider.getInstanceId());
        return client;
    }
}
