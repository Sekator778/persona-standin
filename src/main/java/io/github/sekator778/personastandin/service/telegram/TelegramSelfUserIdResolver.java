package io.github.sekator778.personastandin.service.telegram;

import io.github.sekator778.personastandin.config.BotInstanceProvider;
import io.github.sekator778.personastandin.service.TelegramClientManager;
import io.github.sekator778.personastandin.telegram.TelegramClientFacade;
import it.tdlight.jni.TdApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public final class TelegramSelfUserIdResolver {

    private static final Logger log = LoggerFactory.getLogger(TelegramSelfUserIdResolver.class);

    private final TelegramClientManager telegramClientManager;
    private final BotInstanceProvider botInstanceProvider;
    private final Map<String, Mono<Long>> cache = new ConcurrentHashMap<>();

    public TelegramSelfUserIdResolver(TelegramClientManager telegramClientManager,
                                     BotInstanceProvider botInstanceProvider) {
        this.telegramClientManager = telegramClientManager;
        this.botInstanceProvider = botInstanceProvider;
    }

    public Mono<Long> resolveSelfUserId(String botInstanceId) {
        String resolvedBotId = normalizeBotInstanceId(botInstanceId);
        if (resolvedBotId == null || resolvedBotId.isBlank()) {
            return Mono.empty();
        }
        return cache.computeIfAbsent(resolvedBotId, this::fetchSelfUserIdCached);
    }

    private Mono<Long> fetchSelfUserIdCached(String botInstanceId) {
        return fetchSelfUserId(botInstanceId).cache();
    }

    private Mono<Long> fetchSelfUserId(String botInstanceId) {
        TelegramClientFacade client = telegramClientManager.getClient(botInstanceId);
        if (client == null) {
            log.warn("Cannot resolve self Telegram user id: no Telegram client for botInstanceId={}", botInstanceId);
            return Mono.empty();
        }

        return Mono.fromFuture(() -> client.send(new TdApi.GetMe()))
                .cast(TdApi.User.class)
                .map(user -> user.id)
                .doOnNext(id -> log.info("Resolved self Telegram user id for botInstanceId={}: {}", botInstanceId, id))
                .onErrorResume(error -> {
                    log.warn("Failed to resolve self Telegram user id for botInstanceId={}: {}",
                            botInstanceId, error.getMessage());
                    return Mono.empty();
                });
    }

    private String normalizeBotInstanceId(String raw) {
        if (raw == null || raw.isBlank() || "default-bot".equalsIgnoreCase(raw)) {
            return botInstanceProvider.getInstanceId();
        }
        return raw;
    }
}

