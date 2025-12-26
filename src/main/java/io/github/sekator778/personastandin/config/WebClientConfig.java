package io.github.sekator778.personastandin.config;

import io.netty.channel.ChannelOption;
import io.netty.handler.timeout.ReadTimeoutHandler;
import io.netty.handler.timeout.WriteTimeoutHandler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

@Configuration
public class WebClientConfig {

    @Value("${deepseek.apiUrl}")
    private String deepSeekBaseUrl;

    @Value("${deepseek.apiKey}")
    private String deepSeekApiKey;

    @Value("${deepseek.requestTimeoutSeconds:30}")
    private int requestTimeoutSeconds;

    @Bean
    public WebClient deepSeekWebClient(WebClient.Builder builder) {
        // Configure HttpClient with timeouts.
        HttpClient httpClient = HttpClient.create()
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, requestTimeoutSeconds * 1000)
                .responseTimeout(Duration.ofSeconds(requestTimeoutSeconds)) // Response timeout
                .doOnConnected(conn ->
                        conn.addHandlerLast(new ReadTimeoutHandler(requestTimeoutSeconds, TimeUnit.SECONDS))
                                .addHandlerLast(new WriteTimeoutHandler(requestTimeoutSeconds, TimeUnit.SECONDS)));

        // Define base URL and default headers.
        // Important: DeepSeek API may not have a "base" URL if the path is always full.
        // If apiUrl is a full path, baseUrl is not required,
        // but default headers can still be set.
        // Assume apiUrl is the FULL path to the /chat/completions endpoint.
        return builder
                .clientConnector(new ReactorClientHttpConnector(httpClient)) // Apply timeout settings
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + deepSeekApiKey)
                .build();
    }
}
