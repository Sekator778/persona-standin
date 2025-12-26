package io.github.sekator778.personastandin.controller;

import io.github.sekator778.personastandin.config.ConditionalOnHttpEnabled;
import io.github.sekator778.personastandin.telegram.TelegramClientFacade;
import it.tdlight.jni.TdApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

/**
 * Debug controller for testing direct TDLib API calls.
 * Helps diagnose chat discovery issues.
 */
@RestController
@ConditionalOnHttpEnabled
@RequestMapping("/api/telegram-debug")
public class TelegramDebugController {
    
    private static final Logger log = LoggerFactory.getLogger(TelegramDebugController.class);
    
    private final TelegramClientFacade client;

    public TelegramDebugController(TelegramClientFacade client) {
        this.client = client;
    }
    
    /**
     * Test GetMe API call.
     */
    @GetMapping("/test-getme")
    public Mono<ResponseEntity<String>> testGetMe() {
        return Mono.fromFuture(() -> client.send(new TdApi.GetMe()))
                .cast(TdApi.User.class)
                .map(user -> {
                    String username = "None";
                    if (user.usernames != null && user.usernames.activeUsernames != null && 
                        user.usernames.activeUsernames.length > 0) {
                        username = user.usernames.activeUsernames[0];
                    }
                    
                    boolean isBot = user.type instanceof TdApi.UserTypeBot;
                    
                    return ResponseEntity.ok(String.format(
                            "GetMe Test Results:\n" +
                            "ID: %d\n" +
                            "Name: %s %s\n" +
                            "Username: @%s\n" +
                            "Is Bot: %s\n" +
                            "User Type: %s\n" +
                            "Status: SUCCESS - TDLib connection is working",
                            user.id, user.firstName, user.lastName, 
                            username, isBot, user.type.getClass().getSimpleName()
                    ));
                })
                .onErrorReturn(ResponseEntity.status(500).body("GetMe API call failed"));
    }
    
    /**
     * Direct test of GetChats API call.
     */
    @PostMapping("/test-getchats")
    public Mono<ResponseEntity<String>> testGetChats() {
        return Mono.fromFuture(() -> {
            log.info("Testing direct GetChats API call...");
            TdApi.GetChats getChats = new TdApi.GetChats(new TdApi.ChatListMain(), 100);
            return client.send(getChats);
        })
        .cast(TdApi.Chats.class)
        .map(chats -> {
            StringBuilder result = new StringBuilder();
            result.append("GetChats Test Results:\n");
            result.append(String.format("Chats found: %d\n\n", chats.chatIds.length));
            
            if (chats.chatIds.length == 0) {
                result.append("NO CHATS FOUND!\n");
                result.append("Possible reasons:\n");
                result.append("1. Chats need to be loaded first with LoadChats\n");
                result.append("2. User has no active chats\n");
                result.append("3. TDLib session is not properly initialized\n");
                result.append("4. Authorization state is not ready\n");
            } else {
                result.append("Chat IDs found:\n");
                for (long chatId : chats.chatIds) {
                    result.append(String.format("- %d\n", chatId));
                }
            }
            
            return ResponseEntity.ok(result.toString());
        })
        .onErrorResume(error -> {
            log.error("GetChats failed", error);
            return Mono.just(ResponseEntity.status(500).body(
                    "GetChats API call failed:\n" + 
                    "Error: " + error.getMessage() + "\n" +
                    "This indicates a TDLib integration issue."
            ));
        });
    }
    
    /**
     * Test LoadChats followed by GetChats.
     */
    @PostMapping("/test-loadchats")
    public Mono<ResponseEntity<String>> testLoadChats() {
        return Mono.fromFuture(() -> {
            log.info("Testing LoadChats followed by GetChats...");
            TdApi.LoadChats loadChats = new TdApi.LoadChats(new TdApi.ChatListMain(), 100);
            return client.send(loadChats);
        })
        .then(Mono.fromCallable(() -> {
            // Wait a bit for chats to be loaded
            Thread.sleep(2000);
            return "LoadChats completed";
        }))
        .then(Mono.fromFuture(() -> {
            TdApi.GetChats getChats = new TdApi.GetChats(new TdApi.ChatListMain(), 100);
            return client.send(getChats);
        }))
        .cast(TdApi.Chats.class)
        .map(chats -> {
            return ResponseEntity.ok(String.format(
                    "LoadChats + GetChats Test Results:\n" +
                    "Step 1: LoadChats - SUCCESS\n" +
                    "Step 2: GetChats - Found %d chats\n" +
                    "Status: %s",
                    chats.chatIds.length,
                    chats.chatIds.length > 0 ? "SUCCESS - Chats discovered!" : "NO CHATS - May need investigation"
            ));
        })
        .onErrorResume(error -> {
            log.error("LoadChats test failed", error);
            return Mono.just(ResponseEntity.status(500).body(
                    "LoadChats + GetChats test failed:\n" + 
                    "Error: " + error.getMessage()
            ));
        });
    }
    
    /**
     * Get details of a specific chat.
     */
    @GetMapping("/chat/{chatId}")
    public Mono<ResponseEntity<String>> getChatInfo(@PathVariable Long chatId) {
        return Mono.fromFuture(() -> client.send(new TdApi.GetChat(chatId)))
                .cast(TdApi.Chat.class)
                .map(chat -> {
                    return ResponseEntity.ok(String.format(
                            "Chat Info for ID %d:\n" +
                            "Title: %s\n" +
                            "Type: %s\n" +
                            "Last Message: %s\n" +
                            "Member Count: %s\n" +
                            "Status: Chat exists and is accessible",
                            chatId, chat.title, chat.type.getClass().getSimpleName(),
                            chat.lastMessage != null ? "Yes" : "None",
                            "Unknown" // We'd need additional API calls to get member count
                    ));
                })
                .onErrorReturn(ResponseEntity.status(404).body(
                        String.format("Chat %d not found or not accessible", chatId)
                ));
    }
}
