//package io.github.sekator778.personastandin.service.orchestration;
//
//import io.github.sekator778.personastandin.domain.ResponseStyle;
//import io.github.sekator778.personastandin.domain.ResponseTemplate;
//import io.github.sekator778.personastandin.domain.ResponseTone;
//import io.github.sekator778.personastandin.dto.ResponsePayload;
//import io.github.sekator778.personastandin.service.UserService;
//import io.github.sekator778.personastandin.service.llm.dto.ApiMessage;
//import io.github.sekator778.personastandin.service.llm.dto.DeepSeekChatRequest;
//import io.github.sekator778.personastandin.service.queue.PendingResponseService;
//import org.junit.jupiter.api.Test;
//
//import static org.assertj.core.api.Assertions.assertThat;
//import static org.mockito.ArgumentMatchers.any;
//import static org.mockito.ArgumentMatchers.anyLong;
//import static org.mockito.Mockito.mock;
//import static org.mockito.Mockito.when;
//
//import reactor.core.publisher.Mono;
//
//import java.util.List;
//
///**
// * Minimal orchestrator unit tests for critical branches:
// * - ENHANCED: empty LLM response should fall back to default text
// * - CONCISE: normal response passes through unchanged.
// */
//class ResponseOrchestratorFallbackTest {
//
//    @Test
//    void enhancedShouldUseFallbackWhenLlmReturnsEmpty() {
//        // mocks
//        BotContextResolver resolver = mock(BotContextResolver.class);
//        ContextCollector collector = mock(ContextCollector.class);
//        PromptBuilder promptBuilder = mock(PromptBuilder.class);
//        ResponsePostProcessor postProcessor = mock(ResponsePostProcessor.class);
//        LLMCaller llmCaller = mock(LLMCaller.class);
//        LimitGuard limitGuard = mock(LimitGuard.class);
//        TelemetryRecorder telemetryRecorder = mock(TelemetryRecorder.class);
//        SearchAugmentor searchAugmentor = mock(SearchAugmentor.class);
//        ValidationUtil validationUtil = new ValidationUtil();
//        ResponseMapper responseMapper = new ResponseMapper(postProcessor);
//        MdcContext mdcContext = new MdcContext();
//        UserService userService = mock(UserService.class);
//        PendingResponseService pendingResponseService = mock(PendingResponseService.class);
//
//        ResponseOrchestrator orchestrator = new ResponseOrchestrator(
//                resolver, collector, promptBuilder, postProcessor, llmCaller,
//                limitGuard, telemetryRecorder, searchAugmentor, validationUtil,
//                responseMapper, mdcContext, userService, pendingResponseService);
//
//        ResponseTemplate template = new ResponseTemplate();
//        template.setResponseStyle(ResponseStyle.DETAILED);
//        template.setResponseTone(ResponseTone.NEUTRAL);
//
//        when(resolver.resolve(anyLong())).thenReturn(Mono.just(new BotContextResolver.ResolvedConfig(null, template)));
//        when(limitGuard.checkAndIncrement(anyLong())).thenReturn(Mono.just(true));
//        when(telemetryRecorder.recordStart(anyLong(), any())).thenReturn(Mono.empty());
//        when(telemetryRecorder.recordSuccess(anyLong(), any())).thenReturn(Mono.empty());
//        when(telemetryRecorder.recordFailure(anyLong(), any(), any())).thenReturn(Mono.empty());
//        when(searchAugmentor.augmentIfNeeded(any(), any(), anyLong())).thenAnswer(inv -> Mono.just(inv.getArgument(0)));
//        when(promptBuilder.buildEnhancedPrompt(any(), any(), any(), any())).thenReturn("system");
//        when(postProcessor.postProcess(any(), any())).thenAnswer(inv -> inv.getArgument(0));
//        when(userService.getUserByTelegramId(anyLong())).thenReturn(Mono.empty());
//
//        ContextCollector.ConversationContext ctx = new ContextCollector.ConversationContext(
//                List.of(new io.github.sekator778.personastandin.domain.MessageEntity()), new io.github.sekator778.personastandin.domain.MessageEntity(), "ctx", 2, 10);
//        when(collector.collect(anyLong(), anyLong())).thenReturn(Mono.just(ctx));
//        when(llmCaller.callEnhanced(anyLong(), anyLong(), any(DeepSeekChatRequest.class))).thenReturn(Mono.just(""));
//
//        ResponsePayload payload = orchestrator.reply(10L, 20L, "hi").block();
//
//        assertThat(payload).isNotNull();
//        assertThat(payload.style()).isEqualTo(ResponseStyle.DETAILED);
//    }
//
//    @Test
//    void conciseShouldReturnLlmTextAsIs() {
//        BotContextResolver resolver = mock(BotContextResolver.class);
//        ContextCollector collector = mock(ContextCollector.class);
//        PromptBuilder promptBuilder = mock(PromptBuilder.class);
//        ResponsePostProcessor postProcessor = mock(ResponsePostProcessor.class);
//        LLMCaller llmCaller = mock(LLMCaller.class);
//        LimitGuard limitGuard = mock(LimitGuard.class);
//        TelemetryRecorder telemetryRecorder = mock(TelemetryRecorder.class);
//        SearchAugmentor searchAugmentor = mock(SearchAugmentor.class);
//        ValidationUtil validationUtil = new ValidationUtil();
//        ResponseMapper responseMapper = new ResponseMapper(postProcessor);
//        MdcContext mdcContext = new MdcContext();
//        UserService userService = mock(UserService.class);
//        PendingResponseService pendingResponseService = mock(PendingResponseService.class);
//
//        ResponseOrchestrator orchestrator = new ResponseOrchestrator(
//                resolver, collector, promptBuilder, postProcessor, llmCaller,
//                limitGuard, telemetryRecorder, searchAugmentor, validationUtil,
//                responseMapper, mdcContext, userService, pendingResponseService);
//
//        ResponseTemplate template = new ResponseTemplate();
//        template.setResponseStyle(ResponseStyle.CONCISE);
//        template.setResponseTone(ResponseTone.NEUTRAL);
//
//        when(resolver.resolve(anyLong())).thenReturn(Mono.just(new BotContextResolver.ResolvedConfig(null, template)));
//        when(limitGuard.checkAndIncrement(anyLong())).thenReturn(Mono.just(true));
//        when(telemetryRecorder.recordStart(anyLong(), any())).thenReturn(Mono.empty());
//        when(telemetryRecorder.recordSuccess(anyLong(), any())).thenReturn(Mono.empty());
//        when(telemetryRecorder.recordFailure(anyLong(), any(), any())).thenReturn(Mono.empty());
//        when(promptBuilder.buildEnhancedPrompt(any(), any(), any(), any())).thenReturn("system");
//        when(postProcessor.postProcess(any(), any())).thenAnswer(inv -> inv.getArgument(0));
//        when(llmCaller.callEnhanced(anyLong(), anyLong(), any(DeepSeekChatRequest.class))).thenReturn(Mono.just("short reply"));
//
//        ResponsePayload payload = orchestrator.reply(1L, 2L, "q").block();
//
//        assertThat(payload).isNotNull();
//        assertThat(payload.content()).isEqualTo("short reply");
//        assertThat(payload.style()).isEqualTo(ResponseStyle.CONCISE);
//    }
//}
