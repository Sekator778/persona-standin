//package io.github.sekator778.personastandin.service.maintenance;
//
//import io.github.sekator778.personastandin.domain.ChatConfig;
//import io.github.sekator778.personastandin.repository.ChatConfigRepository;
//import io.github.sekator778.personastandin.service.ChannelService;
//import it.tdlight.client.SimpleTelegramClient;
//import it.tdlight.jni.TdApi;
//import org.junit.jupiter.api.BeforeEach;
//import org.junit.jupiter.api.Test;
//import org.junit.jupiter.api.extension.ExtendWith;
//import org.mockito.ArgumentMatcher;
//import org.mockito.Mock;
//import org.mockito.junit.jupiter.MockitoExtension;
//import reactor.core.publisher.Flux;
//import reactor.core.publisher.Mono;
//import reactor.test.StepVerifier;
//
//import java.time.Instant;
//import java.util.concurrent.CompletableFuture;
//
//import static org.mockito.ArgumentMatchers.*;
//import static org.mockito.Mockito.*;
//
//@ExtendWith(MockitoExtension.class)
//class PrimaryChannelLinkServiceTest {
//
//    @Mock
//    private ChatConfigRepository chatConfigRepository;
//    @Mock
//    private SimpleTelegramClient telegramClient;
//    @Mock
//    private ChannelService channelService;
//
//    private PrimaryChannelLinkService service;
//
//    @BeforeEach
//    void setUp() {
//        service = new PrimaryChannelLinkService(chatConfigRepository, telegramClient, channelService);
//    }
//
//    @Test
//    void linksDiscussionChatToPrimaryChannel() {
//        long discussionChatId = -100500L;
//        long primaryChannelId = -100777L;
//        long discussionSupergroupId = 123L;
//
//        ChatConfig config = new ChatConfig();
//        config.setId(1L);
//        config.setChannelId(discussionChatId);
//
//        TdApi.Chat discussionChat = new TdApi.Chat();
//        discussionChat.id = discussionChatId;
//        discussionChat.title = "Discussion";
//        TdApi.ChatTypeSupergroup discussionType = new TdApi.ChatTypeSupergroup();
//        discussionType.supergroupId = discussionSupergroupId;
//        discussionType.isChannel = false;
//        discussionChat.type = discussionType;
//
//        TdApi.SupergroupFullInfo fullInfo = new TdApi.SupergroupFullInfo();
//        fullInfo.linkedChatId = primaryChannelId;
//
//        TdApi.Chat primaryChat = new TdApi.Chat();
//        primaryChat.id = primaryChannelId;
//        primaryChat.title = "Primary";
//        TdApi.ChatTypeSupergroup primaryType = new TdApi.ChatTypeSupergroup();
//        primaryType.supergroupId = 456L;
//        primaryType.isChannel = true;
//        primaryChat.type = primaryType;
//
//        when(chatConfigRepository.findConfigsMissingPrimaryChannel(any(), anyInt()))
//                .thenReturn(Flux.just(config));
//        when(channelService.findOrCreateChannelAndConfig(any())).thenReturn(Mono.empty());
//        when(chatConfigRepository.updatePrimaryChannelLink(eq(1L), eq(primaryChannelId), any()))
//                .thenReturn(Mono.just(1));
//
//        mockGetChat(discussionChatId, discussionChat);
//        mockSupergroupInfo(discussionSupergroupId, fullInfo);
//        mockGetChat(primaryChannelId, primaryChat);
//
//        StepVerifier.create(service.refreshPrimaryChannelLinks())
//                .expectNext(1)
//                .verifyComplete();
//
//        verify(chatConfigRepository, never()).updatePrimaryChannelCheckedAt(anyLong(), any());
//        verify(chatConfigRepository).updatePrimaryChannelLink(eq(1L), eq(primaryChannelId), any());
//    }
//
//    @Test
//    void marksCheckedWhenLinkedChatMissing() {
//        long discussionChatId = -100999L;
//        long discussionSupergroupId = 321L;
//
//        ChatConfig config = new ChatConfig();
//        config.setId(2L);
//        config.setChannelId(discussionChatId);
//
//        TdApi.Chat discussionChat = new TdApi.Chat();
//        discussionChat.id = discussionChatId;
//        TdApi.ChatTypeSupergroup discussionType = new TdApi.ChatTypeSupergroup();
//        discussionType.supergroupId = discussionSupergroupId;
//        discussionType.isChannel = false;
//        discussionChat.type = discussionType;
//
//        TdApi.SupergroupFullInfo fullInfo = new TdApi.SupergroupFullInfo();
//        fullInfo.linkedChatId = 0;
//
//        when(chatConfigRepository.findConfigsMissingPrimaryChannel(any(), anyInt()))
//                .thenReturn(Flux.just(config));
//        when(chatConfigRepository.updatePrimaryChannelCheckedAt(eq(2L), any()))
//                .thenReturn(Mono.just(1));
//
//        mockGetChat(discussionChatId, discussionChat);
//        mockSupergroupInfo(discussionSupergroupId, fullInfo);
//
//        StepVerifier.create(service.refreshPrimaryChannelLinks())
//                .expectNext(0)
//                .verifyComplete();
//
//        verify(chatConfigRepository, never()).updatePrimaryChannelLink(anyLong(), anyLong(), any(Instant.class));
//        verify(chatConfigRepository).updatePrimaryChannelCheckedAt(eq(2L), any());
//    }
//
//    @Test
//    void doesNotMarkCheckedWhenJoinFails() {
//        long discussionChatId = -100123L;
//        long discussionSupergroupId = 987L;
//        long primaryChannelId = -100456L;
//
//        ChatConfig config = new ChatConfig();
//        config.setId(3L);
//        config.setChannelId(discussionChatId);
//
//        TdApi.Chat discussionChat = new TdApi.Chat();
//        discussionChat.id = discussionChatId;
//        TdApi.ChatTypeSupergroup discussionType = new TdApi.ChatTypeSupergroup();
//        discussionType.supergroupId = discussionSupergroupId;
//        discussionType.isChannel = false;
//        discussionChat.type = discussionType;
//
//        TdApi.SupergroupFullInfo fullInfo = new TdApi.SupergroupFullInfo();
//        fullInfo.linkedChatId = primaryChannelId;
//
//        when(chatConfigRepository.findConfigsMissingPrimaryChannel(any(), anyInt()))
//                .thenReturn(Flux.just(config));
//
//        mockGetChat(discussionChatId, discussionChat);
//        mockSupergroupInfo(discussionSupergroupId, fullInfo);
//        mockGetChatFailure(primaryChannelId);
//        mockJoinChatFailure(primaryChannelId);
//
//        StepVerifier.create(service.refreshPrimaryChannelLinks())
//                .expectNext(0)
//                .verifyComplete();
//
//        verify(chatConfigRepository, never()).updatePrimaryChannelCheckedAt(eq(3L), any());
//        verify(chatConfigRepository, never()).updatePrimaryChannelLink(anyLong(), anyLong(), any());
//    }
//
//    private void mockGetChat(long chatId, TdApi.Chat chat) {
//        when(telegramClient.send(argThat(isGetChat(chatId))))
//                .thenReturn(CompletableFuture.completedFuture(chat));
//    }
//
//    private void mockSupergroupInfo(long supergroupId, TdApi.SupergroupFullInfo info) {
//        when(telegramClient.send(argThat(isGetSupergroupInfo(supergroupId))))
//                .thenReturn(CompletableFuture.completedFuture(info));
//    }
//
//    private void mockGetChatFailure(long chatId) {
//        when(telegramClient.send(argThat(isGetChat(chatId))))
//                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("400: Chat not found")));
//    }
//
//    private void mockJoinChatFailure(long chatId) {
//        when(telegramClient.send(argThat(isJoinChat(chatId))))
//                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("403: Forbidden")));
//    }
//
//    private ArgumentMatcher<TdApi.Function> isGetChat(long chatId) {
//        return function -> function instanceof TdApi.GetChat getChat && getChat.chatId == chatId;
//    }
//
//    private ArgumentMatcher<TdApi.Function> isGetSupergroupInfo(long supergroupId) {
//        return function -> function instanceof TdApi.GetSupergroupFullInfo getInfo
//                && getInfo.supergroupId == supergroupId;
//    }
//
//    private ArgumentMatcher<TdApi.Function> isJoinChat(long chatId) {
//        return function -> function instanceof TdApi.JoinChat joinChat && joinChat.chatId == chatId;
//    }
//}
