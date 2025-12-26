package io.github.sekator778.personastandin.service.startup;

import io.github.sekator778.personastandin.telegram.TelegramClientFacade;
import it.tdlight.jni.TdApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.concurrent.CompletableFuture;

/**
 * Implementation of ChatDiscoveryService that uses TDLib API to discover chats
 * where the bot is present and can access messages.
 */
@Service
public class ChatDiscoveryServiceImpl implements ChatDiscoveryService {

    private static final Logger log = LoggerFactory.getLogger(ChatDiscoveryServiceImpl.class);

    private final TelegramClientFacade client;
    private final Mono<TdApi.User> selfUserMono;
    private final Mono<Long> selfUserIdMono;

    private static final int CHAT_LIST_LIMIT = 1000; // Maximum chats to load per request
    private static final long CHAT_LOAD_TIMEOUT_MS = 30000; // 30 seconds timeout

    public ChatDiscoveryServiceImpl(TelegramClientFacade client) {
        this.client = client;
        this.selfUserMono = Mono.fromFuture(() -> client.send(new TdApi.GetMe()))
                .cast(TdApi.User.class)
                .cache();
        this.selfUserIdMono = selfUserMono.map(user -> user.id);
    }

    @Override
    public Flux<ChatInfo> discoverAvailableChats() {
        log.info("Starting chat discovery process...");

        return Mono.fromFuture(this::loadAllChats)
                .flatMapMany(chatIds -> Flux.fromIterable(chatIds))
                .flatMap(this::getChatDetails)
                .filter(chatInfo -> chatInfo.canReadMessages() && chatInfo.isAccessible())
                .doOnNext(chatInfo -> log.debug("Discovered accessible chat: {} (ID: {})",
                        chatInfo.title(), chatInfo.chatId()))
                .doOnComplete(() -> log.info("Chat discovery completed"))
                .onErrorResume(throwable -> {
                    log.error("Error during chat discovery", throwable);
                    return Flux.empty();
                });
    }

    @Override
    public Mono<ChatInfo> getChatDetails(Long chatId) {
        return Mono.fromFuture(() -> client.send(new TdApi.GetChat(chatId)))
                .cast(TdApi.Chat.class)
                .flatMap(chat -> {
                    // Get last message information
                    Mono<Long> lastMessageIdMono = getLastMessageId(chatId);
                    Mono<Instant> lastMessageDateMono = getLastMessageDate(chat);
                    Mono<Boolean> canReadMono = canReadMessagesInChat(chatId);
                    Mono<Boolean> canSendMono = canSendMessagesInChat(chatId);

                    return Mono.zip(lastMessageIdMono, lastMessageDateMono, canReadMono, canSendMono)
                            .map(tuple -> new ChatInfo(
                                    chatId,
                                    chat.title,
                                    chat.type,
                                    tuple.getT1(),
                                    tuple.getT2(),
                                    tuple.getT3(),
                                    tuple.getT4(),
                                    isAccessibleChat(chat),
                                    getMemberCount(chat)
                            ));
                })
                .onErrorResume(throwable -> {
                    log.warn("Could not get details for chat {}: {}", chatId, throwable.getMessage());
                    return Mono.empty();
                });
    }

    @Override
    public Mono<Boolean> canReadMessagesInChat(Long chatId) {
        // Try to get chat history with limit 1 to test access
        TdApi.GetChatHistory getChatHistory = new TdApi.GetChatHistory(
                chatId,
                0, // from_message_id (0 means from the last message)
                0, // offset
                1, // limit (just test with 1 message)
                false // only_local
        );

        return Mono.fromFuture(() -> client.send(getChatHistory))
                .cast(TdApi.Messages.class)
                .map(messages -> true) // If we get messages, we can read them
                .onErrorReturn(false); // If error, we can't read messages
    }

    @Override
    public Mono<Boolean> canSendMessagesInChat(Long chatId) {
        return selfUserIdMono
                .flatMap(userId -> {
                    TdApi.MessageSenderUser member = new TdApi.MessageSenderUser();
                    member.userId = userId;
                    return Mono.fromFuture(() -> client.send(new TdApi.GetChatMember(chatId, member)));
                })
                .cast(TdApi.ChatMember.class)
                .map(this::hasSendRights)
                .onErrorResume(error -> {
                    log.warn("Could not check send permissions for chat {}: {}", chatId, error.getMessage());
                    return Mono.just(false);
                });
    }

    private boolean hasSendRights(TdApi.ChatMember member) {
        TdApi.ChatMemberStatus status = member.status;
        switch (status.getConstructor()) {
            case TdApi.ChatMemberStatusCreator.CONSTRUCTOR:
            case TdApi.ChatMemberStatusAdministrator.CONSTRUCTOR:
            case TdApi.ChatMemberStatusMember.CONSTRUCTOR:
                return true;
            case TdApi.ChatMemberStatusRestricted.CONSTRUCTOR:
                TdApi.ChatMemberStatusRestricted restricted = (TdApi.ChatMemberStatusRestricted) status;
                return restricted.isMember && restricted.permissions != null && restricted.permissions.canSendBasicMessages;
            default:
                return false;
        }
    }

    @Override
    public Mono<TdApi.User> getBotUserInfo() {
        return selfUserMono.doOnNext(user -> log.info("Bot user info: {} {} (ID: {})",
                user.firstName, user.lastName, user.id));
    }

    private CompletableFuture<java.util.List<Long>> loadAllChats() {
        log.info("Loading chats using TDLib API (GetChats + LoadChats with update handlers)...");

        CompletableFuture<java.util.List<Long>> resultFuture = new CompletableFuture<>();
        java.util.List<Long> chatIds = new java.util.concurrent.CopyOnWriteArrayList<>();
        java.util.concurrent.atomic.AtomicInteger pendingRequests = new java.util.concurrent.atomic.AtomicInteger(4);
        java.util.concurrent.atomic.AtomicBoolean handlerActive = new java.util.concurrent.atomic.AtomicBoolean(true);

        // Register temporary UpdateNewChat handler to receive chats as they are loaded
        client.addUpdateHandler(TdApi.UpdateNewChat.class, update -> {
            if (!handlerActive.get()) {
                return; // Handler is deactivated, ignore updates
            }

            TdApi.Chat chat = ((TdApi.UpdateNewChat) update).chat;
            if (!chatIds.contains(chat.id)) {
                chatIds.add(chat.id);
                log.debug("Discovered chat via UpdateNewChat: '{}' (ID: {}, Type: {})",
                    chat.title, chat.id, chat.type.getClass().getSimpleName());
            }
        });

        log.info("Registered UpdateNewChat handler, fetching already loaded chats...");
        log.info("Sending GetChats request for main list...");

        // Step 1: Get already loaded chats from main list
        client.send(new TdApi.GetChats(new TdApi.ChatListMain(), CHAT_LIST_LIMIT))
            .whenComplete((mainChats, mainError) -> {
                if (mainError == null) {
                    TdApi.Chats chats = (TdApi.Chats) mainChats;
                    for (long chatId : chats.chatIds) {
                        if (!chatIds.contains(chatId)) {
                            chatIds.add(chatId);
                            log.debug("Added chat ID from GetChats(main): {}", chatId);
                        }
                    }
                    log.info("✅ Retrieved {} already loaded chats from main list", chats.chatIds.length);
                } else {
                    log.warn("❌ Could not get main chat list: {}", mainError.getMessage());
                }

                int remaining = pendingRequests.decrementAndGet();
                log.debug("GetChats(main) completed, remaining requests: {}", remaining);
                checkCompletionAndFinalize(resultFuture, chatIds, handlerActive, pendingRequests);
            });

        // Step 2: Get already loaded chats from archive
        log.info("Sending GetChats request for archive...");
        client.send(new TdApi.GetChats(new TdApi.ChatListArchive(), CHAT_LIST_LIMIT))
            .whenComplete((archiveChats, archiveError) -> {
                if (archiveError == null) {
                    TdApi.Chats chats = (TdApi.Chats) archiveChats;
                    for (long chatId : chats.chatIds) {
                        if (!chatIds.contains(chatId)) {
                            chatIds.add(chatId);
                            log.debug("Added chat ID from GetChats(archive): {}", chatId);
                        }
                    }
                    log.info("✅ Retrieved {} already loaded chats from archive", chats.chatIds.length);
                } else {
                    log.debug("Could not get archived chats: {}", archiveError.getMessage());
                }

                int remaining = pendingRequests.decrementAndGet();
                log.debug("GetChats(archive) completed, remaining requests: {}", remaining);
                checkCompletionAndFinalize(resultFuture, chatIds, handlerActive, pendingRequests);
            });

        // Step 3: Load more chats from main list (in case not all are loaded)
        log.info("Sending LoadChats request for main list...");
        client.send(new TdApi.LoadChats(new TdApi.ChatListMain(), CHAT_LIST_LIMIT))
            .whenComplete((mainResult, mainError) -> {
                if (mainError != null) {
                    String errorMsg = mainError.getMessage();
                    if (errorMsg != null && errorMsg.contains("404")) {
                        log.info("✅ Main chat list fully loaded (404 - all chats already in memory)");
                    } else {
                        log.warn("❌ Error loading main chat list: {}", errorMsg);
                    }
                } else {
                    log.info("✅ LoadChats (main) request completed successfully");
                }

                int remaining = pendingRequests.decrementAndGet();
                log.debug("LoadChats(main) completed, remaining requests: {}", remaining);
                checkCompletionAndFinalize(resultFuture, chatIds, handlerActive, pendingRequests);
            });

        // Step 4: Load more chats from archive
        log.info("Sending LoadChats request for archive...");
        client.send(new TdApi.LoadChats(new TdApi.ChatListArchive(), CHAT_LIST_LIMIT))
            .whenComplete((archiveResult, archiveError) -> {
                if (archiveError != null) {
                    String errorMsg = archiveError.getMessage();
                    if (errorMsg != null && errorMsg.contains("404")) {
                        log.info("✅ Archived chat list fully loaded (404 - all chats already in memory)");
                    } else {
                        log.debug("No archived chats or error: {}", errorMsg);
                    }
                } else {
                    log.info("✅ LoadChats (archive) request completed successfully");
                }

                int remaining = pendingRequests.decrementAndGet();
                log.debug("LoadChats(archive) completed, remaining requests: {}", remaining);
                checkCompletionAndFinalize(resultFuture, chatIds, handlerActive, pendingRequests);
            });

        // Set timeout to ensure we don't wait forever
        CompletableFuture.delayedExecutor(CHAT_LOAD_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            .execute(() -> {
                if (!resultFuture.isDone()) {
                    log.warn("Chat loading timeout ({} ms) reached. Completing with {} chats discovered so far",
                        CHAT_LOAD_TIMEOUT_MS, chatIds.size());
                    cleanupAndComplete(resultFuture, chatIds, handlerActive);
                }
            });

        return resultFuture;
    }

    private void checkCompletionAndFinalize(
            CompletableFuture<java.util.List<Long>> resultFuture,
            java.util.List<Long> chatIds,
            java.util.concurrent.atomic.AtomicBoolean handlerActive,
            java.util.concurrent.atomic.AtomicInteger pendingRequests) {

        if (pendingRequests.get() == 0) {
            // Both requests completed, wait a bit for remaining updates to arrive
            log.debug("All LoadChats requests completed. Waiting {} ms for remaining updates...", 3000);

            CompletableFuture.delayedExecutor(3000, java.util.concurrent.TimeUnit.MILLISECONDS)
                .execute(() -> cleanupAndComplete(resultFuture, chatIds, handlerActive));
        }
    }

    private void cleanupAndComplete(
            CompletableFuture<java.util.List<Long>> resultFuture,
            java.util.List<Long> chatIds,
            java.util.concurrent.atomic.AtomicBoolean handlerActive) {

        if (resultFuture.isDone()) {
            return; // Already completed
        }

        // Deactivate the handler so it stops processing updates
        handlerActive.set(false);
        log.debug("Deactivated UpdateNewChat handler");

        log.info("=================================================================");
        log.info("🎯 Chat loading complete. Total chats discovered: {}", chatIds.size());
        if (chatIds.size() > 0) {
            log.info("Chat IDs: {}", chatIds);
        } else {
            log.warn("⚠️ No chats discovered! This might indicate a problem with TDLib connection or authorization.");
        }
        log.info("=================================================================");

        resultFuture.complete(new java.util.ArrayList<>(chatIds));
    }


    private Mono<Long> getLastMessageId(Long chatId) {
        TdApi.GetChatHistory getChatHistory = new TdApi.GetChatHistory(
                chatId, 0, 0, 1, false
        );

        return Mono.fromFuture(() -> client.send(getChatHistory))
                .cast(TdApi.Messages.class)
                .map(messages -> {
                    if (messages.messages.length > 0) {
                        return messages.messages[0].id;
                    }
                    return 0L; // No messages
                })
                .onErrorReturn(0L);
    }

    private Mono<Instant> getLastMessageDate(TdApi.Chat chat) {
        if (chat.lastMessage != null) {
            return Mono.just(Instant.ofEpochSecond(chat.lastMessage.date));
        }
        return Mono.just(Instant.EPOCH); // Very old date if no last message
    }

    private boolean isAccessibleChat(TdApi.Chat chat) {
        // Check if chat is accessible based on various factors
        switch (chat.type.getConstructor()) {
            case TdApi.ChatTypePrivate.CONSTRUCTOR:
                return true; // Private chats are usually accessible

            case TdApi.ChatTypeBasicGroup.CONSTRUCTOR:
                return true; // Basic groups where bot is member

            case TdApi.ChatTypeSupergroup.CONSTRUCTOR:
                TdApi.ChatTypeSupergroup supergroup = (TdApi.ChatTypeSupergroup) chat.type;
                // Check if it's a channel or supergroup and if we have access
                return !supergroup.isChannel || canAccessChannel(chat);

            case TdApi.ChatTypeSecret.CONSTRUCTOR:
                return false; // Secret chats are not supported for bots

            default:
                return false;
        }
    }

    private boolean canAccessChannel(TdApi.Chat chat) {
        // For channels, we need to check if we have read access
        // This is a basic check - in practice, you might want to verify permissions
        // Note: TdApi.ChatPermissions doesn't have canSendMessages field in this version
        // We'll use a simple check based on chat availability
        return chat.permissions != null;
    }

    private int getMemberCount(TdApi.Chat chat) {
        switch (chat.type.getConstructor()) {
            case TdApi.ChatTypeBasicGroup.CONSTRUCTOR:
                TdApi.ChatTypeBasicGroup basicGroup = (TdApi.ChatTypeBasicGroup) chat.type;
                // Note: To get exact member count, we'd need to call GetBasicGroup
                return -1; // Unknown for now

            case TdApi.ChatTypeSupergroup.CONSTRUCTOR:
                TdApi.ChatTypeSupergroup supergroup = (TdApi.ChatTypeSupergroup) chat.type;
                // Note: To get exact member count, we'd need to call GetSupergroup
                return -1; // Unknown for now

            case TdApi.ChatTypePrivate.CONSTRUCTOR:
                return 2; // Private chat always has 2 members

            default:
                return -1; // Unknown
        }
    }
}
