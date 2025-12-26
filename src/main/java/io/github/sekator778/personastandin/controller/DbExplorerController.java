package io.github.sekator778.personastandin.controller;

import io.github.sekator778.personastandin.config.ConditionalOnHttpEnabled;
import io.github.sekator778.personastandin.dto.*;
import io.github.sekator778.personastandin.service.admin.DbExplorerService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

import java.util.List;

@RestController
@ConditionalOnHttpEnabled
@RequestMapping("/api/admin/db/explorer")
public class DbExplorerController {

    private static final Logger uiLog = LoggerFactory.getLogger("frontend.ui");

    private final DbExplorerService dbExplorerService;

    public DbExplorerController(DbExplorerService dbExplorerService) {
        this.dbExplorerService = dbExplorerService;
    }

    @GetMapping("/schemas")
    public Mono<List<DbSchemaDto>> schemas() {
        uiLog.info("UI:dbExplorer.schemas");
        return dbExplorerService.listSchemas();
    }

    @GetMapping("/schemas/{schema}/tables")
    public Mono<List<DbTableDto>> tables(@PathVariable String schema) {
        uiLog.info("UI:dbExplorer.tables schema={}", schema);
        return dbExplorerService.listTables(schema);
    }

    @GetMapping("/schemas/{schema}/tables/{table}/meta")
    public Mono<DbTableMetaDto> tableMeta(@PathVariable String schema, @PathVariable String table) {
        uiLog.info("UI:dbExplorer.tableMeta schema={} table={}", schema, table);
        return dbExplorerService.getTableMeta(schema, table);
    }

    @PostMapping("/query")
    public Mono<DbQueryResponseDto> query(@RequestBody DbQueryRequestDto request) {
        int selectCount = request == null || request.select() == null ? 0 : request.select().size();
        int filterCount = request == null || request.filters() == null ? 0 : request.filters().size();
        uiLog.info(
                "UI:dbExplorer.query schema={} table={} select={} filters={} limit={} offset={}",
                request == null ? null : request.schema(),
                request == null ? null : request.table(),
                selectCount,
                filterCount,
                request == null ? null : request.limit(),
                request == null ? null : request.offset()
        );
        return dbExplorerService.query(request);
    }
}
