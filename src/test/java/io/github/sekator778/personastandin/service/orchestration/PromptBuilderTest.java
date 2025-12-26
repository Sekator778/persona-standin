package io.github.sekator778.personastandin.service.orchestration;

import io.github.sekator778.personastandin.domain.ResponseTemplate;
import io.github.sekator778.personastandin.domain.ResponseTone;
import io.github.sekator778.personastandin.domain.User;
import io.github.sekator778.personastandin.domain.ChatConfig;
import io.github.sekator778.personastandin.domain.LlmParameters;
import io.github.sekator778.personastandin.domain.RateLimits;
import io.github.sekator778.personastandin.domain.ResponseFormat;
import io.github.sekator778.personastandin.service.UserService;
import io.github.sekator778.personastandin.service.humanization.PersonaService;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.assertj.core.api.Assertions.assertThat;

class PromptBuilderTest {

    @Test
    void shouldBuildPromptWithTemplateAndUserPrefs() {
        PersonaService personaService = Mockito.mock(PersonaService.class);
        UserService userService = Mockito.mock(UserService.class);
        Mockito.when(personaService.buildPersonaSystemPrompt(Mockito.any(), Mockito.anyString())).thenReturn("persona");
        Mockito.when(userService.buildPersonalizedPrompt(Mockito.any(User.class), Mockito.anyString())).thenReturn("user-prefs");

        PromptBuilder builder = new PromptBuilder(personaService, userService);
        ResponseTemplate template = new ResponseTemplate();
        template.setResponseTone(ResponseTone.EMPATHETIC);
        template.setMaxResponseLength(100);

        User user = new User();
        String prompt = builder.buildEnhancedPrompt(template, "base", "auto", user);

        assertThat(prompt).contains("persona");
        assertThat(prompt).contains("user-prefs");
        assertThat(prompt).contains("\"prompt_template\": \"base\"");
        assertThat(prompt).contains("\"language\": \"auto\"");
    }

    @Test
    void shouldIncludeLlmParametersBlock() {
        PersonaService personaService = Mockito.mock(PersonaService.class);
        UserService userService = Mockito.mock(UserService.class);
        Mockito.when(personaService.buildPersonaSystemPrompt(Mockito.any(), Mockito.anyString())).thenReturn("persona");
        Mockito.when(userService.buildPersonalizedPrompt(Mockito.any(User.class), Mockito.anyString())).thenReturn("user-prefs");

        PromptBuilder builder = new PromptBuilder(personaService, userService);
        ResponseTemplate template = new ResponseTemplate();

        ChatConfig chatConfig = new ChatConfig();
        chatConfig.setEnabled(true);
        chatConfig.setMultiStageEnabled(true);

        RateLimits rateLimits = new RateLimits(1L);
        LlmParameters llmParameters = new LlmParameters(1L);
        llmParameters.setModelName("deepseek-chat");
        llmParameters.setResponseFormat(ResponseFormat.JSON);

        String prompt = builder.buildEnhancedPrompt(
                template,
                chatConfig,
                rateLimits,
                llmParameters,
                "fallback",
                "auto",
                null,
                null,
                null
        );

        assertThat(prompt).contains("\"llm_parameters\"");
        assertThat(prompt).contains("\"model_name\": \"deepseek-chat\"");
        assertThat(prompt).contains("\"response_format\": \"JSON\"");
        assertThat(prompt).contains("\"multi_stage_enabled\": true");
    }
}
