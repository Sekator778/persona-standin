package io.github.sekator778.personastandin.telegram;

import it.tdlight.ExceptionHandler;
import it.tdlight.client.CommandHandler;
import it.tdlight.client.Result;
import it.tdlight.client.GenericResultHandler;
import it.tdlight.client.GenericUpdateHandler;
import it.tdlight.jni.TdApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.CompletableFuture;

/**
 * No-op implementation used when Telegram integration is disabled
 * (e.g. during tests). All methods log and immediately complete.
 */
public final class DisabledTelegramClient implements TelegramClientFacade {

    private static final Logger log = LoggerFactory.getLogger(DisabledTelegramClient.class);

    @Override
    public <T extends TdApi.Object> CompletableFuture<T> send(TdApi.Function<T> function) {
        log.debug("Telegram disabled: ignoring send({})", function.getClass().getSimpleName());
        return CompletableFuture.failedFuture(new IllegalStateException("Telegram integration disabled"));
    }

    @Override
    public <T extends TdApi.Object> void send(TdApi.Function<T> function, GenericResultHandler<T> handler) {
        log.debug("Telegram disabled: ignoring send({}) with handler", function.getClass().getSimpleName());
        handler.onResult(Result.ofError(new IllegalStateException("Telegram disabled")));
    }

    @Override
    public <T extends TdApi.Update> void addUpdateHandler(Class<T> type, GenericUpdateHandler<? super T> handler) {
        log.debug("Telegram disabled: ignoring addUpdateHandler({})", type.getSimpleName());
    }

    @Override
    public void addUpdatesHandler(GenericUpdateHandler<TdApi.Update> handler) {
        log.debug("Telegram disabled: ignoring addUpdatesHandler");
    }

    @Override
    public void addUpdateExceptionHandler(ExceptionHandler handler) {
        // no-op
    }

    @Override
    public void addDefaultExceptionHandler(ExceptionHandler handler) {
        // no-op
    }

    @Override
    public void addCommandHandler(String command, CommandHandler handler) {
        // no-op
    }
}
