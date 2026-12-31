package com.healthmanagement.backend.apple;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.healthmanagement.backend.apple.AppleDtos.ImportRunView;
import com.healthmanagement.backend.health.HealthController;
import com.healthmanagement.backend.security.HealthUserPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/apple/import")
public class AppleImportController {
    private final AppleImportService importService;
    private final AppleImportRepository repository;
    private final ObjectMapper objectMapper;

    public AppleImportController(AppleImportService importService, AppleImportRepository repository,
            ObjectMapper objectMapper) {
        this.importService = importService;
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    /** Accepts the Apple Health export .zip; the import continues asynchronously. */
    @PostMapping("/export-zip")
    public ResponseEntity<ImportRunView> uploadExportZip(@AuthenticationPrincipal HealthUserPrincipal actor,
            @RequestParam("file") MultipartFile file) throws IOException {
        long userId = HealthController.requireActor(actor == null ? null : actor.id());
        long runId = importService.startImport(userId,
                file.getOriginalFilename() == null ? "apple_health_export.zip" : file.getOriginalFilename(),
                file.getSize(), file.getInputStream());
        return ResponseEntity.accepted().body(view(repository.findRun(userId, runId)));
    }

    @GetMapping("/runs")
    public List<ImportRunView> runs(@AuthenticationPrincipal HealthUserPrincipal actor,
            @RequestParam(defaultValue = "20") int limit) {
        long userId = HealthController.requireActor(actor == null ? null : actor.id());
        int bounded = Math.clamp(limit, 1, 100);
        return repository.listRuns(userId, bounded).stream().map(this::view).toList();
    }

    @GetMapping("/runs/{id}")
    public ImportRunView run(@AuthenticationPrincipal HealthUserPrincipal actor, @PathVariable long id) {
        long userId = HealthController.requireActor(actor == null ? null : actor.id());
        var run = repository.findRun(userId, id);
        if (run == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Import run not found.");
        }
        return view(run);
    }

    private ImportRunView view(com.healthmanagement.backend.jooq.tables.pojos.AppleImportRuns run) {
        return new ImportRunView(run.getId(), run.getFileName(), run.getFileSizeBytes(),
                instant(run.getExportDate()), run.getStatus(), run.getErrorMessage(),
                parseJson(run.getCountsJson()), parseJson(run.getMeInfoJson()),
                instant(run.getStartedAt()), instant(run.getFinishedAt()));
    }

    private Map<String, Object> parseJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private static Instant instant(LocalDateTime time) {
        return time == null ? null : time.toInstant(ZoneOffset.UTC);
    }
}
