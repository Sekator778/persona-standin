package io.github.sekator778.personastandin.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BotInstanceIdNormalizerTest {

    @Test
    void splitCandidatesShouldParsePostgresArrayStyle() {
        assertThat(BotInstanceIdNormalizer.splitCandidates("{25147715, 37904005}"))
                .containsExactly("25147715", "37904005");
    }

    @Test
    void normalizeSingleOrDefaultShouldPickFirstCandidate() {
        assertThat(BotInstanceIdNormalizer.normalizeSingleOrDefault("{a,b}", "fallback"))
                .isEqualTo("a");
    }

    @Test
    void normalizeSingleOrDefaultShouldUseDefaultForDefaultBot() {
        assertThat(BotInstanceIdNormalizer.normalizeSingleOrDefault("default-bot", "25147715"))
                .isEqualTo("25147715");
    }
}

