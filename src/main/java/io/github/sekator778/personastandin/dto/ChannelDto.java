package io.github.sekator778.personastandin.dto;

public record ChannelDto(
        Long chatId,
        String title,
        boolean isChannel
) {}
