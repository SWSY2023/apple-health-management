package com.healthmanagement.backend.health;

import com.healthmanagement.backend.health.HealthDtos.DailyMeasurement;
import com.healthmanagement.backend.health.HealthDtos.ImportRequest;
import com.healthmanagement.backend.health.HealthDtos.WriteResult;
import com.healthmanagement.backend.security.HealthUserPrincipal;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;

@RestController
public class HealthController {
    private final HealthService service;

    public HealthController(HealthService service) {
        this.service = service;
    }

    @GetMapping("/api/body-composition")
    public List<DailyMeasurement> bodyComposition(@AuthenticationPrincipal HealthUserPrincipal actor,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.bodyComposition(requireActor(actor == null ? null : actor.id()), from, to);
    }

    @PostMapping("/api/health/import")
    public WriteResult importLegacy(@AuthenticationPrincipal HealthUserPrincipal actor,
            @Valid @RequestBody ImportRequest request) {
        return service.importLegacy(requireActor(actor == null ? null : actor.id()), request);
    }

    public static long requireActor(Long userId) {
        if (userId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication is required.");
        }
        return userId;
    }
}
