package com.gis.warplan.web;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.gis.warplan.domain.FunctionalityCodes;
import com.gis.warplan.domain.Theme;
import com.gis.warplan.service.AccessService;
import com.gis.warplan.service.ThemeAllotmentService;
import com.gis.warplan.service.ThemeAllotmentService.Holder;
import com.gis.warplan.service.ThemeService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Reading themes only needs a login (theme resolve / CHOOSE_THEME); changes need MANAGE_THEMES. */
@RestController
@RequestMapping("/api/v1/themes")
public class ThemeController {

    private final ThemeService themes;
    private final ThemeAllotmentService allotment;
    private final AccessService access;

    public ThemeController(ThemeService themes, ThemeAllotmentService allotment, AccessService access) {
        this.themes = themes;
        this.allotment = allotment;
        this.access = access;
    }

    @GetMapping
    public List<ThemeResponse> list() {
        access.requirePrincipal();
        return themes.list().stream().map(this::toResponse).toList();
    }

    @GetMapping(params = "page")
    public PageResponse<ThemeResponse> listPaged(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String holderKind,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        access.requirePrincipal();
        List<ThemeResponse> rows = themes.list().stream()
                .map(this::toResponse)
                .filter(row -> ListPaging.matches(q, row.name(), row.description(), row.holderName()))
                .filter(row -> holderKind == null || holderKind.isBlank()
                        || holderKind.equalsIgnoreCase(row.holderKind()))
                .toList();
        return PageResponse.slice(rows, page, size);
    }

    @GetMapping("/{id}")
    public ThemeResponse get(@PathVariable Long id) {
        access.requirePrincipal();
        return toResponse(themes.get(id));
    }

    @PostMapping
    public ResponseEntity<ThemeResponse> create(@Valid @RequestBody ThemeRequest request) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_THEMES);
        Theme theme = themes.create(request.name(), request.description(), request.defaultTheme(), request.configJson());
        return ResponseEntity.status(HttpStatus.CREATED).body(toResponse(theme));
    }

    @PutMapping("/{id}")
    public ThemeResponse update(@PathVariable Long id, @Valid @RequestBody ThemeRequest request) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_THEMES);
        return toResponse(themes.update(id, request.name(), request.description(), request.defaultTheme(),
                request.configJson()));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_THEMES);
        themes.delete(id);
        return ResponseEntity.noContent().build();
    }

    public record ThemeRequest(
            @NotBlank @Size(max = 120) String name,
            @Size(max = 500) String description,
            Boolean defaultTheme,
            Map<String, Object> configJson) {
    }

    public record ThemeResponse(Long id, String name, String description, boolean defaultTheme,
            Map<String, Object> configJson, String holderKind, Long holderId, String holderName, boolean loginTheme,
            Instant createdAt, Instant updatedAt) {
    }

    private ThemeResponse toResponse(Theme theme) {
        Holder holder = allotment.holderOf(theme.getId());
        return new ThemeResponse(theme.getId(), theme.getName(), theme.getDescription(), theme.isDefaultTheme(),
                theme.getConfigJson(), holder.kind(), holder.id(), holder.name(), holder.loginTheme(),
                theme.getCreatedAt(), theme.getUpdatedAt());
    }
}
