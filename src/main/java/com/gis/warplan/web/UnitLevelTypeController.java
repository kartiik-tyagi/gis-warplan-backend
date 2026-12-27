package com.gis.warplan.web;

import java.util.List;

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
import com.gis.warplan.domain.UnitLevelType;
import com.gis.warplan.service.AccessService;
import com.gis.warplan.service.UnitLevelTypeService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Unit level types feed the node-type "Level" dropdown. Any signed-in user may read them
 * (the node-type form needs the choices); rows are managed under Enum Management.
 */
@RestController
@RequestMapping("/api/v1/unit-level-types")
public class UnitLevelTypeController {

    private final UnitLevelTypeService unitLevelTypes;
    private final AccessService access;

    public UnitLevelTypeController(UnitLevelTypeService unitLevelTypes, AccessService access) {
        this.unitLevelTypes = unitLevelTypes;
        this.access = access;
    }

    @GetMapping
    public List<UnitLevelTypeResponse> list() {
        access.requirePrincipal();
        return unitLevelTypes.list().stream().map(UnitLevelTypeResponse::of).toList();
    }

    @GetMapping(params = "page")
    public PageResponse<UnitLevelTypeResponse> listPaged(
            @RequestParam(required = false) String q,
            @RequestParam(name = "sideIds", required = false) List<Long> sideIds,
            @RequestParam(name = "services", required = false) List<Long> services,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        access.requirePrincipal();
        List<UnitLevelTypeResponse> rows = unitLevelTypes.list().stream()
                .map(UnitLevelTypeResponse::of)
                .filter(row -> ListPaging.matches(q, row.name()))
                .filter(row -> overlaps(row.sides(), sideIds))
                .filter(row -> overlaps(row.services(), services))
                .toList();
        return PageResponse.slice(rows, page, size);
    }

    private static boolean overlaps(List<Long> scope, List<Long> selected) {
        if (selected == null || selected.isEmpty() || scope == null || scope.isEmpty()) {
            return true;
        }
        return scope.stream().anyMatch(selected::contains);
    }

    /** Levels whose side/service scope overlaps the selection. Repeat params: {@code ?sideIds=1&sideIds=2&services=3}. */
    @GetMapping("/choices")
    public List<UnitLevelTypeResponse> choices(
            @RequestParam(name = "sideIds", required = false) List<Long> sideIds,
            @RequestParam(name = "services", required = false) List<Long> services) {
        access.requirePrincipal();
        return unitLevelTypes.choices(sideIds, services).stream().map(UnitLevelTypeResponse::of).toList();
    }

    @GetMapping("/{id}")
    public UnitLevelTypeResponse get(@PathVariable Long id) {
        access.requirePrincipal();
        return UnitLevelTypeResponse.of(unitLevelTypes.get(id));
    }

    @PostMapping
    public ResponseEntity<UnitLevelTypeResponse> create(@Valid @RequestBody UnitLevelTypeRequest request) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_ENUMS);
        UnitLevelType row = unitLevelTypes.create(request.name(), request.sides(), request.services(),
                request.minLevel(), request.maxLevel());
        return ResponseEntity.status(HttpStatus.CREATED).body(UnitLevelTypeResponse.of(row));
    }

    @PutMapping("/{id}")
    public UnitLevelTypeResponse update(@PathVariable Long id, @Valid @RequestBody UnitLevelTypeRequest request) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_ENUMS);
        return UnitLevelTypeResponse.of(unitLevelTypes.update(id, request.name(), request.sides(), request.services(),
                request.minLevel(), request.maxLevel()));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_ENUMS);
        unitLevelTypes.delete(id);
        return ResponseEntity.noContent().build();
    }

    public record UnitLevelTypeRequest(
            @NotBlank @Size(max = 120) String name,
            List<Long> sides,
            List<Long> services,
            @NotNull Integer minLevel,
            Integer maxLevel) {
    }

    public record UnitLevelTypeResponse(Long id, String name, List<Long> sides, List<Long> services,
            Integer minLevel, Integer maxLevel) {

        static UnitLevelTypeResponse of(UnitLevelType row) {
            return new UnitLevelTypeResponse(row.getId(), row.getName(),
                    row.getSides() == null ? List.of() : row.getSides(),
                    row.getServices() == null ? List.of() : row.getServices(),
                    row.getMinLevel(), row.getMaxLevel());
        }
    }
}
