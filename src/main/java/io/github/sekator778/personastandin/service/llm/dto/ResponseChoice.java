package io.github.sekator778.personastandin.service.llm.dto;

/**
 * @author Sekator
 * @created 27 Apr, 2025
 */
public record ResponseChoice(
        // @JsonProperty("finish_reason") String finishReason, // optional
        int index,
        ResponseMessage message
        // Logprobs logprobs // optional
) {}
