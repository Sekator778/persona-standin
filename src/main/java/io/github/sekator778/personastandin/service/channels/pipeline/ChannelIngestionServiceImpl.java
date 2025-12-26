package io.github.sekator778.personastandin.service.channels.pipeline;

import io.github.sekator778.personastandin.domain.Channel;
import io.github.sekator778.personastandin.domain.ChatConfig;
import io.github.sekator778.personastandin.domain.ProcessingPhase;
import io.github.sekator778.personastandin.repository.ChannelRepository;
import io.github.sekator778.personastandin.repository.ChatConfigRepository;
import io.github.sekator778.personastandin.config.BotInstanceProvider;
import io.github.sekator778.personastandin.service.ChannelService;
import io.github.sekator778.personastandin.service.startup.ChatDiscoveryService;
import io.github.sekator778.personastandin.telegram.TelegramClientFacade;
import it.tdlight.jni.TdApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Instant;

/**
 * Implementation of Phase 1: Channel Ingestion.
 * Ensures the bot can access the channel, joins + mutes when needed,
 * and materializes ChatConfig rows for downstream phases.
 */
@Service
public final class ChannelIngestionServiceImpl implements ChannelIngestionService {

    private static final Logger log = LoggerFactory.getLogger(ChannelIngestionServiceImpl.class);
    private static final String JOIN_STATUS_JOINED = "joined";
    private static final String MUTE_STATUS_MUTED = "muted";
    private static final int MUTE_FOREVER_SECONDS = Integer.MAX_VALUE;

    private final ChannelRepository channelRepository;
    private final ChatConfigRepository chatConfigRepository;
    private final ChannelService channelService;
    private final ChatDiscoveryService chatDiscoveryService;
    private final TelegramClientFacade telegramClient;
    private final BotInstanceProvider botInstanceProvider;

    public ChannelIngestionServiceImpl(ChannelRepository channelRepository,
                                       ChatConfigRepository chatConfigRepository,
                                       ChannelService channelService,
                                       ChatDiscoveryService chatDiscoveryService,
                                       TelegramClientFacade telegramClient,
                                       BotInstanceProvider botInstanceProvider) {
        this.channelRepository = channelRepository;
        this.chatConfigRepository = chatConfigRepository;
        this.channelService = channelService;
        this.chatDiscoveryService = chatDiscoveryService;
        this.telegramClient = telegramClient;
        this.botInstanceProvider = botInstanceProvider;
    }

    @Override
    public Mono<Boolean> processChannel(Channel channel) {
        long chatId = channel.getChatId();
        log.debug("Phase 1 (Ingestion): Processing tgscan channel {} ({})", chatId, channel.getTitle());

        channel.setLastIngestionAttemptAt(Instant.now());

        return channelRepository.save(channel)
                .then(ensureAccessible(channel))
                .onErrorResume(error -> {
                    log.error("Phase 1 (Ingestion): Failed for channel {}: {}", chatId, error.getMessage());
                    return Mono.just(false);
                });
    }

    private Mono<Boolean> ensureAccessible(Channel channel) {
        long chatId = channel.getChatId();

        return chatDiscoveryService.getChatDetails(chatId)
                .flatMap(chatInfo -> markChannelIngested(channel, chatInfo))
                .switchIfEmpty(Mono.defer(() -> attemptJoinAndMute(channel)
                        .then(chatDiscoveryService.getChatDetails(chatId))
                        .flatMap(chatInfo -> markChannelIngested(channel, chatInfo))
                        .switchIfEmpty(Mono.fromRunnable(() ->
                                        log.warn("Phase 1 (Ingestion): Unable to fetch chat {} after join attempt", chatId))
                                .thenReturn(false))));
    }

    private Mono<Boolean> markChannelIngested(Channel channel, ChatDiscoveryService.ChatInfo chatInfo) {
        long chatId = chatInfo.chatId();
        return channelService.findOrCreateChannelAndConfig(chatInfo)
                .then(markConfigIngested(chatId))
                .flatMap(configUpdated -> configUpdated
                        ? updateJoinMetadata(channel).thenReturn(true)
                        : Mono.just(false));
    }

    private Mono<Boolean> markConfigIngested(long chatId) {
        return chatConfigRepository.findByChannelChatId(chatId)
                .flatMap(config -> setConfigIngested(config).thenReturn(true))
                .switchIfEmpty(Mono.defer(() -> {
                    log.warn("Phase 1 (Ingestion): Chat {} missing ChatConfig after creation attempt", chatId);
                    return Mono.just(false);
                }));
    }

    private Mono<ChatConfig> setConfigIngested(ChatConfig config) {
        config.setProcessingPhase(ProcessingPhase.INGESTED);
        config.setLastPhase1At(Instant.now());
        config.setLastProcessingError(null);
        return chatConfigRepository.save(config)
                .doOnSuccess(saved -> log.info("Phase 1 (Ingestion): Marked config {} for chat {} as INGESTED",
                        saved.getId(), saved.getChannelId()));
    }

    private Mono<Channel> updateJoinMetadata(Channel channel) {
        boolean needsUpdate = false;
        if (channel.getJoinStatus() == null || !JOIN_STATUS_JOINED.equalsIgnoreCase(channel.getJoinStatus())) {
            channel.setJoinStatus(JOIN_STATUS_JOINED);
            needsUpdate = true;
        }
        if (channel.getJoinedAt() == null) {
            channel.setJoinedAt(Instant.now());
            needsUpdate = true;
        }

        if (!needsUpdate) {
            return Mono.just(channel);
        }

        return channelRepository.save(channel);
    }

    private Mono<Boolean> attemptJoinAndMute(Channel channel) {
        return sendJoinRequest(channel)
                .then(muteChannel(channel))
                .thenReturn(true);
    }

    private Mono<Void> sendJoinRequest(Channel channel) {
        long chatId = channel.getChatId();
        log.info("Phase 1 (Ingestion): Sending JoinChat (primaryInstanceId={}) for {}",
                botInstanceProvider.getInstanceId(), chatId);

        int attempts = channel.getJoinAttempts() == null ? 0 : channel.getJoinAttempts();
        channel.setJoinAttempts(attempts + 1);

        return channelRepository.save(channel)
                .then(Mono.fromFuture(() -> telegramClient.send(new TdApi.JoinChat(chatId))))
                .onErrorResume(error -> {
                    if (isAlreadyParticipantError(error)) {
                        log.info("Phase 1 (Ingestion): Bot already joined chat {}, continuing", chatId);
                        return Mono.empty();
                    }
                    return Mono.error(error);
                })
                .doOnSuccess(ignored -> log.info("Phase 1 (Ingestion): JoinChat succeeded for {}", chatId))
                .then(Mono.defer(() -> {
                    channel.setJoinStatus(JOIN_STATUS_JOINED);
                    if (channel.getJoinedAt() == null) {
                        channel.setJoinedAt(Instant.now());
                    }
                    return channelRepository.save(channel).then();
                }));
    }

    private Mono<Void> muteChannel(Channel channel) {
        long chatId = channel.getChatId();
        TdApi.ChatNotificationSettings settings = new TdApi.ChatNotificationSettings();
        settings.muteFor = MUTE_FOREVER_SECONDS;
        TdApi.SetChatNotificationSettings request =
                new TdApi.SetChatNotificationSettings(chatId, settings);

        return Mono.fromFuture(() -> telegramClient.send(request))
                .doOnSuccess(ignored -> log.info("Phase 1 (Ingestion): Muted chat {} (primaryInstanceId={})",
                        chatId, botInstanceProvider.getInstanceId()))
                .then(Mono.defer(() -> {
                    channel.setMuteStatus(MUTE_STATUS_MUTED);
                    return channelRepository.save(channel).then();
                }));
    }

    private boolean isAlreadyParticipantError(Throwable error) {
        String message = error.getMessage();
        return message != null && message.contains("USER_ALREADY_PARTICIPANT");
    }
}
