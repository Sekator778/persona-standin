package io.github.sekator778.personastandin.service.admin;

import io.github.sekator778.personastandin.dto.ChannelDto;
import io.github.sekator778.personastandin.dto.ChatConfigDto;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface AdminService {
    Flux<ChannelDto> findAllChannels();

    Mono<ChatConfigDto> getConfig(Long channelId);

    Mono<ChatConfigDto> saveConfig(Long channelId, ChatConfigDto dto);

    Mono<Void> logoutAndDeleteSession();
}
