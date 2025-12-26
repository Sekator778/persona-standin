package io.github.sekator778.personastandin.service;

import io.github.sekator778.personastandin.config.TelegramAccountProperties;
import io.github.sekator778.personastandin.config.TelegramAccountProperties.Account;
import io.github.sekator778.personastandin.config.BotInstanceProvider;
import io.github.sekator778.personastandin.telegram.TdLightTelegramClient;
import io.github.sekator778.personastandin.telegram.TelegramClientFacade;
import it.tdlight.Init;
import it.tdlight.Log;
import it.tdlight.Slf4JLogMessageHandler;
import it.tdlight.client.APIToken;
import it.tdlight.client.AuthenticationSupplier;
import it.tdlight.client.SimpleTelegramClient;
import it.tdlight.client.SimpleTelegramClientBuilder;
import it.tdlight.client.SimpleTelegramClientFactory;
import it.tdlight.client.TDLibSettings;
import it.tdlight.jni.TdApi;
import it.tdlight.util.UnsupportedNativeLibraryException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.*;

@Service
public class TelegramClientManager {

    private static final Logger log = LoggerFactory.getLogger(TelegramClientManager.class);

    private final TelegramAccountProperties properties;
    private final BotInstanceProvider botInstanceProvider;
    private final Map<String, TelegramClientFacade> clients = new ConcurrentHashMap<>();

    public TelegramClientManager(TelegramAccountProperties properties,
                                 BotInstanceProvider botInstanceProvider) {
        this.properties = properties;
        this.botInstanceProvider = botInstanceProvider;
    }

    @PostConstruct
    public void init() throws UnsupportedNativeLibraryException {
        Init.init();
        Log.setLogMessageHandler(1, new Slf4JLogMessageHandler());
        if (properties.getAccounts() == null || properties.getAccounts().isEmpty()) {
            log.warn("No telegram accounts configured under telegram.accounts");
            return;
        }

        log.info("Telegram accounts configured: {}", properties.getAccounts().stream()
                .map(Account::getBotId)
                .filter(id -> id != null && !id.isBlank())
                .toList());
        log.info("Primary bot instance requested (bot.persona-ids[0]) = {}", botInstanceProvider.getInstanceId());

        SimpleTelegramClientFactory factory = new SimpleTelegramClientFactory();
        for (Account acc : properties.getAccounts()) {
            if (acc.getBotId() == null || acc.getApiId() == null || acc.getApiHash() == null) {
                log.warn("Skipping telegram account with missing fields: {}", acc);
                continue;
            }
            try {
                TelegramClientFacade client = buildClient(factory, acc);
                clients.put(acc.getBotId(), client);
                log.info("Telegram client initialized for botId={}", acc.getBotId());
            } catch (Exception e) {
                log.error("Failed to initialize Telegram client for botId={}: {}", acc.getBotId(), e.getMessage(), e);
            }
        }

        String primaryBotId = botInstanceProvider.getInstanceId();
        if (primaryBotId != null && !primaryBotId.isBlank() && !clients.containsKey(primaryBotId)) {
            log.warn("Primary bot instance {} has no initialized Telegram client; available botIds={}",
                    primaryBotId, clients.keySet());
        } else {
            log.info("Telegram clients initialized: botIds={}", clients.keySet());
        }
    }

    public TelegramClientFacade getClient(String botId) {
        return clients.get(botId);
    }

    public TelegramClientFacade getAnyClient() {
        String primaryBotId = botInstanceProvider.getInstanceId();
        if (primaryBotId != null && !primaryBotId.isBlank()) {
            TelegramClientFacade primaryClient = clients.get(primaryBotId);
            if (primaryClient != null) {
                return primaryClient;
            }
        }
        return clients.values().stream().findFirst().orElse(null);
    }

    private TelegramClientFacade buildClient(SimpleTelegramClientFactory factory, Account acc) throws Exception {
        Path sessionRoot = Path.of(acc.getSessionsDirectory() != null ? acc.getSessionsDirectory() : "./tdlib-sessions/" + acc.getBotId());
        Path dbPath = sessionRoot.resolve("data");
        Path filesPath;
        if (acc.getFilesDirectory() != null && !acc.getFilesDirectory().isBlank()) {
            filesPath = Path.of(acc.getFilesDirectory());
        } else if (properties.getSharedFilesDirectory() != null && !properties.getSharedFilesDirectory().isBlank()) {
            filesPath = Path.of(properties.getSharedFilesDirectory());
        } else {
            filesPath = sessionRoot.resolve("files");
        }

        TDLibSettings settings = TDLibSettings.create(new APIToken(acc.getApiId(), acc.getApiHash()));
        settings.setDatabaseDirectoryPath(dbPath);
        settings.setDownloadedFilesDirectoryPath(filesPath);
        settings.setDeviceModel("SpringUserBot");
        settings.setSystemLanguageCode("en");
        settings.setApplicationVersion("1.0.0");

        SimpleTelegramClientBuilder clientBuilder = factory.builder(settings);
        CountDownLatch authLatch = new CountDownLatch(1);
        clientBuilder.addUpdateHandler(TdApi.UpdateAuthorizationState.class, update -> {
            TdApi.AuthorizationState st = update.authorizationState;
            if (st instanceof TdApi.AuthorizationStateReady || st instanceof TdApi.AuthorizationStateClosed || st instanceof TdApi.AuthorizationStateClosing) {
                authLatch.countDown();
            }
        });

        AuthenticationSupplier<?> authenticationData = AuthenticationSupplier.consoleLogin();
        SimpleTelegramClient client = clientBuilder.build(authenticationData);

        boolean authorized = authLatch.await(5, TimeUnit.MINUTES);
        if (!authorized) {
            client.close();
            throw new IllegalStateException("Authorization timeout for botId=" + acc.getBotId());
        }
        return new TdLightTelegramClient(client);
    }

    // Additional configuration bean for allowed command chat ID
    @Bean
    public Long allowedCommandChatId(@Value("${telegram.allowedCommandChatId:567654669}") Long chatId) {
        log.info("Allowed command chat ID configured: {}", chatId);
        return chatId;
    }

    // Create a thread pool for background tasks such as media downloads.
    // Pool size can be configured (for example, 5 threads).
    @Bean(name = "mediaTaskExecutor")
    public ExecutorService mediaTaskExecutor() {
        // Use cached or fixed pool depending on expected load.
        // return Executors.newCachedThreadPool();
        return Executors.newFixedThreadPool(5, r -> {
            Thread t = new Thread(r);
            t.setName("media-downloader-" + t.threadId());
            t.setDaemon(true); // Keep threads daemon so they do not block JVM shutdown.
            return t;
        });
    }
}
