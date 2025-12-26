package io.github.sekator778.personastandin.service;

import reactor.core.publisher.Mono;

public interface MediaStorageService {
    /**
     * Downloads a file from Telegram (via TDLib fileId),
     * moves it into {storageDir}/{chatId}/, and returns a relative path.
     * @return A Mono emitting the relative path of the stored file, or empty if storage fails.
     */
    Mono<String> storeMedia(Long chatId, long fileId, String originalFileName);
}
