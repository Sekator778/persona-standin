package io.github.sekator778.personastandin.service.ranking;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@Service
public final class MessageRankingServiceImpl implements MessageRankingService {
    
    private static final Logger log = LoggerFactory.getLogger(MessageRankingServiceImpl.class);
    
    private final DatabaseClient databaseClient;

    public MessageRankingServiceImpl(DatabaseClient databaseClient) {
        this.databaseClient = databaseClient;
    }

    @Override
    public Mono<Void> recalculateImportance(double halfLifeHours) {
        return databaseClient.sql("SELECT tgscan.fn_recalc_importance(:halfLifeHours)")
                .bind("halfLifeHours", halfLifeHours)
                .then()
                .doOnSuccess(unused -> log.debug("Recalculated message importance with half-life {}h", halfLifeHours))
                .doOnError(error -> log.error("Error recalculating importance", error));
    }

    @Override
    public String calculateContentHash(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        try {
            // Normalize text (same as Python implementation)
            String normalized = String.join(" ", text.trim().split("\\s+")).toLowerCase();
            
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(normalized.getBytes(StandardCharsets.UTF_8));
            
            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) {
                    hexString.append('0');
                }
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (Exception e) {
            log.warn("Failed to calculate content hash", e);
            return "";
        }
    }
}
