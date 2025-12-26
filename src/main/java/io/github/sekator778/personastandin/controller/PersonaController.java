package io.github.sekator778.personastandin.controller;

import io.github.sekator778.personastandin.config.ConditionalOnHttpEnabled;
import io.github.sekator778.personastandin.dto.BotPersonaDto;
import io.github.sekator778.personastandin.dto.PersonaBundleSummaryDto;
import io.github.sekator778.personastandin.service.humanization.PersonaAdminService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@ConditionalOnHttpEnabled
@RequestMapping("/api/admin/persona")
public class PersonaController {

    private static final Logger uiLog = LoggerFactory.getLogger("frontend.ui");
    private final PersonaAdminService personaAdminService;

    public PersonaController(PersonaAdminService personaAdminService) {
        this.personaAdminService = personaAdminService;
    }

    @GetMapping
    public Flux<PersonaBundleSummaryDto> listBundles() {
        uiLog.info("UI:persona:bundles");
        return personaAdminService.listBundles();
    }

    @GetMapping("/{botId}")
    public Flux<BotPersonaDto> listByBot(@PathVariable String botId) {
        uiLog.info("UI:persona:list botId={}", botId);
        return personaAdminService.list(botId);
    }

    @GetMapping("/{botId}/{lang}")
    public Mono<ResponseEntity<BotPersonaDto>> get(@PathVariable String botId, @PathVariable String lang) {
        uiLog.info("UI:persona:get botId={} lang={}", botId, lang);
        return personaAdminService.get(botId, lang)
                .map(ResponseEntity::ok)
                .defaultIfEmpty(ResponseEntity.notFound().build());
    }

    @PutMapping("/{botId}/{lang}")
    public Mono<ResponseEntity<BotPersonaDto>> upsert(
            @PathVariable String botId,
            @PathVariable String lang,
            @RequestBody BotPersonaDto dto) {
        uiLog.info("UI:persona:upsert botId={} lang={} name={}", botId, lang, dto.name());
        return personaAdminService.upsert(botId, lang, dto)
                .map(ResponseEntity::ok)
                .onErrorResume(e -> {
                    uiLog.warn("UI:persona:upsert error botId={} lang={} msg={}", botId, lang, e.getMessage());
                    return Mono.just(ResponseEntity.badRequest().build());
                });
    }
}
