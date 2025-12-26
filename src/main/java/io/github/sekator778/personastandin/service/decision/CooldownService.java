package io.github.sekator778.personastandin.service.decision;

import org.springframework.cache.annotation.CachePut;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

@Service
public class CooldownService {
    // Returns null if no cooldown is active, otherwise a non-null value.
    @Cacheable(value = "cooldowns", key = "#chatId")
    public Boolean isCooldownActive(long chatId) {
        return null;
    }

    // Sets cooldown for 30 minutes.
    @CachePut(value = "cooldowns", key = "#chatId")
    public Boolean activateCooldown(long chatId) {
        return true;
    }
}
