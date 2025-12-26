package io.github.sekator778.personastandin.repository;

import io.github.sekator778.personastandin.domain.ProblematicChat;
import org.springframework.data.r2dbc.repository.R2dbcRepository;
import reactor.core.publisher.Mono;

public interface ProblematicChatRepository extends R2dbcRepository<ProblematicChat, Long> {

    /**
     * Convenience finder used by the guard to log additional details when a chat is blocked.
     */
    Mono<ProblematicChat> findByChannelChatId(Long channelChatId);
}
