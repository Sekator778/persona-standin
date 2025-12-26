//package io.github.sekator778.personastandin.service.orchestration;
//
//import io.github.sekator778.personastandin.domain.ResponseTemplate;
//import io.github.sekator778.personastandin.dto.ResponsePayload;
//import io.github.sekator778.personastandin.service.llm.dto.ApiMessage;
//import io.github.sekator778.personastandin.service.llm.dto.DeepSeekChatRequest;
//import io.github.sekator778.personastandin.service.UserService;
//import io.github.sekator778.personastandin.service.queue.PendingResponseService;
//import org.junit.jupiter.api.BeforeEach;
//import org.junit.jupiter.api.Disabled;
//import org.junit.jupiter.api.Test;
//import org.mockito.ArgumentCaptor;
//import reactor.core.publisher.Mono;
//
//import java.time.Duration;
//import java.util.List;
//
//import static org.assertj.core.api.Assertions.assertThat;
//import static org.mockito.ArgumentMatchers.anyLong;
//import static org.mockito.ArgumentMatchers.anyString;
//import static org.mockito.ArgumentMatchers.eq;
//import static org.mockito.Mockito.*;
//
//class ResponseOrchestratorTest {
//
//    private BotContextResolver resolver;
//    private ContextCollector collector;
//    private PromptBuilder promptBuilder;
//    private ResponsePostProcessor postProcessor;
//    private LLMCaller llmCaller;
//    private LimitGuard limitGuard;
//    private TelemetryRecorder telemetryRecorder;
//    private SearchAugmentor searchAugmentor;
//    private ValidationUtil validationUtil;
//    private ResponseMapper responseMapper;
//    private MdcContext mdcContext;
//    private UserService userService;
//    private PendingResponseService pendingResponseService;
//    private ResponseOrchestrator orchestrator;
//
//    @BeforeEach
//    void setUp() {
//        resolver = mock(BotContextResolver.class);
//        collector = mock(ContextCollector.class);
//        promptBuilder = mock(PromptBuilder.class);
//        postProcessor = mock(ResponsePostProcessor.class);
//        llmCaller = mock(LLMCaller.class);
//        limitGuard = mock(LimitGuard.class);
//        telemetryRecorder = mock(TelemetryRecorder.class);
//        searchAugmentor = mock(SearchAugmentor.class);
//        validationUtil = new ValidationUtil();
//        responseMapper = new ResponseMapper(postProcessor);
//        mdcContext = mock(MdcContext.class);
//        userService = mock(UserService.class);
//        pendingResponseService = mock(PendingResponseService.class);
//
//        orchestrator = new ResponseOrchestrator(
//                resolver, collector, promptBuilder, postProcessor, llmCaller,
//                limitGuard, telemetryRecorder, searchAugmentor, validationUtil,
//                responseMapper, mdcContext, userService, pendingResponseService);
//    }
//
//    @Disabled("Orchestrator wiring under refactor; enable after end-to-end reactive chain is stabilized")
//    void enhancedFlowShouldCallLlmAndMapResponse() {
//        ResponseTemplate template = new ResponseTemplate();
//        when(resolver.resolve(anyLong())).thenReturn(Mono.just(new BotContextResolver.ResolvedConfig(null, template)));
//        when(limitGuard.checkAndIncrement(eq(1L))).thenReturn(Mono.just(true));
//        when(telemetryRecorder.recordStart(anyLong(), anyString())).thenReturn(Mono.empty());
//        when(telemetryRecorder.recordSuccess(anyLong(), anyString())).thenReturn(Mono.empty());
//        when(searchAugmentor.augmentIfNeeded(anyString(), anyString(), anyLong())).thenAnswer(inv -> Mono.just(inv.getArgument(0)));
//        when(promptBuilder.buildEnhancedPrompt(eq(template), anyString(), anyString(), any())).thenReturn("system");
//        when(postProcessor.postProcess(anyString(), any())).thenAnswer(inv -> inv.getArgument(0));
//        when(userService.getUserByTelegramId(anyLong())).thenReturn(Mono.empty());
//        when(mdcContext.withTrace(anyLong(), anyLong(), anyString(), any())).thenAnswer(inv -> inv.getArgument(3));
//
//        ContextCollector.ConversationContext ctx = new ContextCollector.ConversationContext(
//                List.of(), new io.github.sekator778.personastandin.domain.MessageEntity(), "", 0, 0);
//        when(collector.collect(anyLong(), anyLong())).thenReturn(Mono.just(ctx));
//
//        ArgumentCaptor<DeepSeekChatRequest> requestCaptor = ArgumentCaptor.forClass(DeepSeekChatRequest.class);
//        when(llmCaller.callEnhanced(anyLong(), anyLong(), requestCaptor.capture())).thenReturn(Mono.just("raw-response"));
//
//        ResponsePayload payload = orchestrator.reply(1L, 2L, "hi").block(Duration.ofSeconds(5));
//        verify(limitGuard, times(1)).checkAndIncrement(1L);
//        verify(resolver, times(1)).resolve(1L);
//        verify(collector, times(1)).collect(1L, 2L);
//        verify(promptBuilder, atLeastOnce()).buildEnhancedPrompt(eq(template), anyString(), anyString(), any());
//        verify(llmCaller, times(1)).callEnhanced(anyLong(), anyLong(), any());
//        assertThat(payload).isNotNull();
//        assertThat(payload.content()).isEqualTo("raw-response");
//
//        DeepSeekChatRequest built = requestCaptor.getValue();
//        assertThat(built.messages()).isNotEmpty();
//        assertThat(built.messages().get(0)).extracting(ApiMessage::role).isEqualTo("system");
//    }
//}
