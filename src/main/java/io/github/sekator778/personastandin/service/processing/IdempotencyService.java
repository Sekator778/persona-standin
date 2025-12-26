package io.github.sekator778.personastandin.service.processing;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

@Service
public class IdempotencyService {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyService.class);

    // Use Guava Cache to expire old entries automatically (TTL).
    private final Cache<String, Boolean> processedMessages = CacheBuilder.newBuilder()
            .expireAfterWrite(15, TimeUnit.MINUTES) // Keep keys for 15 minutes
            .build();

    /**
     * Checks whether a message with this key is already being processed.
     * If not, "locks" the key and returns true.
     * If yes, returns false.
     *
     * @param idempotencyKey Unique operation key (for example, "chatId:messageId")
     * @return true if processing can start, false if this is a duplicate
     */
    public boolean checkAndSet(String idempotencyKey) {
        // getIfPresent returns null if the key is missing.
        if (processedMessages.getIfPresent(idempotencyKey) != null) {
            log.warn("Idempotency check failed: key '{}' is already being processed.", idempotencyKey);
            return false; // Duplicate
        }
        // Key is absent; lock it and allow processing.
        processedMessages.put(idempotencyKey, true);
        log.debug("Idempotency check passed: key '{}' is new.", idempotencyKey);
        return true;
    }
}
