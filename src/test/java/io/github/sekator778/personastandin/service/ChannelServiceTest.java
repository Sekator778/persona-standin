//package io.github.sekator778.personastandin.service;
//
//import io.github.sekator778.personastandin.domain.Channel;
//import io.github.sekator778.personastandin.domain.ChatConfig;
//import io.github.sekator778.personastandin.repository.ChannelRepository;
//import io.github.sekator778.personastandin.repository.ChatConfigRepository;
//import io.github.sekator778.personastandin.repository.TriggerConditionRepository;
//import io.github.sekator778.personastandin.service.cache.SyncEnabledChatsCache;
//import io.github.sekator778.personastandin.service.startup.ChatDiscoveryService;
//import org.junit.jupiter.api.BeforeEach;
//import org.junit.jupiter.api.Test;
//import org.junit.jupiter.api.extension.ExtendWith;
//import org.mockito.ArgumentCaptor;
//import org.mockito.Mock;
//import org.mockito.junit.jupiter.MockitoExtension;
//import reactor.core.publisher.Mono;
//import reactor.test.StepVerifier;
//
//import java.time.Instant;
//
//import static org.assertj.core.api.Assertions.assertThat;
//import static org.mockito.ArgumentMatchers.any;
//import static org.mockito.Mockito.*;
//
//@ExtendWith(MockitoExtension.class)
//class ChannelServiceTest {
//
//    @Mock
//    private ChannelRepository channelRepository;
//    @Mock
//    private ChatConfigRepository chatConfigRepository;
//    @Mock
//    private SyncEnabledChatsCache syncEnabledChatsCache;
//    @Mock
//    private TriggerConditionRepository triggerConditionRepository;
//
//    private ChannelService channelService;
//
//    @BeforeEach
//    void setUp() {
//        channelService = new ChannelService(
//                channelRepository,
//                chatConfigRepository,
//                null,
//                syncEnabledChatsCache,
//                triggerConditionRepository
//        );
//    }
//
//    @Test
//    void createsChannelAndDefaultConfigWhenMissing() {
//        long chatId = -1001234567890L;
//        ChatDiscoveryService.ChatInfo chatInfo = new ChatDiscoveryService.ChatInfo(
//                chatId,
//                "Test chat",
//                null,
//                null,
//                null,
//                true,
//                true,
//                0
//        );
//
//        when(channelRepository.findByChatId(chatId)).thenReturn(Mono.empty());
//        when(channelRepository.save(any(Channel.class))).thenAnswer(invocation -> {
//            Channel channel = invocation.getArgument(0);
//            channel.markPersisted();
//            return Mono.just(channel);
//        });
//        when(chatConfigRepository.save(any(ChatConfig.class))).thenAnswer(invocation ->
//                Mono.just(invocation.getArgument(0)));
//
//        StepVerifier.create(channelService.findOrCreateChannelAndConfig(chatInfo))
//                .expectNextMatches(channel -> channel.getChatId().equals(chatId))
//                .verifyComplete();
//
//        ArgumentCaptor<Channel> channelCaptor = ArgumentCaptor.forClass(Channel.class);
//        verify(channelRepository).save(channelCaptor.capture());
//
//        ArgumentCaptor<ChatConfig> configCaptor = ArgumentCaptor.forClass(ChatConfig.class);
//        verify(chatConfigRepository).save(configCaptor.capture());
//        ChatConfig savedConfig = configCaptor.getValue();
//        Channel persistedChannel = channelCaptor.getValue();
//
//        assertThat(savedConfig.getChannelId()).isEqualTo(chatId);
//        assertThat(savedConfig.isSyncEnabled()).isFalse();
//        assertThat(savedConfig.getAutoSyncEnabled()).isFalse();
//        assertThat(persistedChannel.getJoinStatus()).isEqualToIgnoringCase("joined");
//        assertThat(persistedChannel.getJoinedAt()).isNotNull();
//
//        verify(syncEnabledChatsCache).invalidate(chatId);
//    }
//
//    @Test
//    void skipsConfigCreationWhenBotNotJoined() {
//        long chatId = -100222L;
//        Channel existing = new Channel().markPersisted();
//        existing.setChatId(chatId);
//        existing.setTitle("Readonly");
//        existing.setJoinStatus("left");
//
//        ChatDiscoveryService.ChatInfo chatInfo = new ChatDiscoveryService.ChatInfo(
//                chatId,
//                "Readonly",
//                null,
//                null,
//                null,
//                false,
//                false,
//                0
//        );
//
//        when(channelRepository.findByChatId(chatId)).thenReturn(Mono.just(existing));
//
//        StepVerifier.create(channelService.findOrCreateChannelAndConfig(chatInfo))
//                .expectNext(existing)
//                .verifyComplete();
//
//        verify(chatConfigRepository, never()).findByChannelChatId(anyLong());
//        verify(chatConfigRepository, never()).save(any());
//    }
//
//    @Test
//    void reusesExistingChannelWithLegacyIdentifier() {
//        long legacyId = 2132956701L;
//        long prefixedId = -1002132956701L;
//
//        Channel existing = new Channel().markPersisted();
//        existing.setChatId(legacyId);
//        existing.setTitle("Test Channel");
//        existing.setJoinStatus("joined");
//        existing.setJoinedAt(Instant.now());
//        existing.setChannel(Boolean.FALSE);
//
//        ChatDiscoveryService.ChatInfo chatInfo = new ChatDiscoveryService.ChatInfo(
//                prefixedId,
//                "Test Channel",
//                null,
//                null,
//                null,
//                true,
//                true,
//                0
//        );
//
//        when(channelRepository.findByChatId(prefixedId)).thenReturn(Mono.empty());
//        when(channelRepository.findByChatId(legacyId)).thenReturn(Mono.just(existing));
//        when(chatConfigRepository.findByChannelChatId(legacyId)).thenReturn(Mono.empty());
//        when(chatConfigRepository.save(any(ChatConfig.class))).thenAnswer(invocation ->
//                Mono.just(invocation.getArgument(0)));
//
//        StepVerifier.create(channelService.findOrCreateChannelAndConfig(chatInfo))
//                .expectNext(existing)
//                .verifyComplete();
//
//        verify(channelRepository, never()).save(any(Channel.class));
//        verify(chatConfigRepository).save(any(ChatConfig.class));
//        verify(syncEnabledChatsCache).invalidate(legacyId);
//    }
//}
