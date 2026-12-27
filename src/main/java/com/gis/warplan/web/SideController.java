package com.gis.warplan.web;

import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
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

import com.gis.warplan.domain.Country;
import com.gis.warplan.domain.FunctionalityCodes;
import com.gis.warplan.domain.Side;
import com.gis.warplan.service.AccessService;
import com.gis.warplan.service.SideService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Signed-in users can read sides; changes need MANAGE_SIDES.
 * Side Apex only lists, reads, and updates the side they administer.
 */
@RestController
@RequestMapping("/api/v1/sides")
public class SideController {

    private final SideService sides;
    private final AccessService access;

    public SideController(SideService sides, AccessService access) {
        this.sides = sides;
        this.access = access;
    }

    @GetMapping
    public List<SideResponse> list() {
        access.requirePrincipal();
        return sides.list().stream().map(SideResponse::of).toList();
    }

    @GetMapping(params = "page")
    public PageResponse<SideResponse> listPaged(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String kind,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        access.requirePrincipal();
        List<SideResponse> rows = sides.list().stream()
                .map(SideResponse::of)
                .filter(row -> kind == null || kind.isBlank() || kind.equalsIgnoreCase(row.kind()))
                .filter(row -> ListPaging.matches(q, row.name(), row.countryLabel(), row.description()))
                .toList();
        return PageResponse.slice(rows, page, size);
    }

    /** Real-world countries that may be allotted to a side. */
    @GetMapping("/countries")
    public List<CountryOption> countries() {
        access.requirePrincipal();
        return Arrays.stream(Country.values())
                .sorted(Comparator.comparing(Country::label, String.CASE_INSENSITIVE_ORDER))
                .map(CountryOption::of)
                .toList();
    }

    @GetMapping("/{id}")
    public SideResponse get(@PathVariable Long id) {
        access.requirePrincipal();
        return SideResponse.of(sides.get(id));
    }

    @PostMapping
    public ResponseEntity<SideResponse> create(@Valid @RequestBody SideRequest request) {
        access.requireAnyFunctionality(FunctionalityCodes.MANAGE_SIDES, FunctionalityCodes.MANAGE_STANDARD_ORBAT);
        Side side = sides.create(request.name(), request.description(), request.colour(), request.icon(),
                request.themeId(), request.country());
        return ResponseEntity.status(HttpStatus.CREATED).body(SideResponse.of(side));
    }

    @PutMapping("/{id}")
    public SideResponse update(@PathVariable Long id, @Valid @RequestBody SideRequest request) {
        access.requireAnyFunctionality(FunctionalityCodes.MANAGE_SIDES, FunctionalityCodes.MANAGE_STANDARD_ORBAT);
        return SideResponse.of(sides.update(id, request.name(), request.description(), request.colour(),
                request.icon(), request.themeId(), request.country()));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_SIDES);
        sides.delete(id);
        return ResponseEntity.noContent().build();
    }

    public record SideRequest(
            @NotBlank @Size(max = 120) String name,
            @Size(max = 500) String description,
            @Pattern(regexp = "^#[0-9A-Fa-f]{6}$") String colour,
            @Size(max = 300) String icon,
            Long themeId,
            Country country) {
    }

    public record CountryOption(String code, String label) {
        static CountryOption of(Country country) {
            return new CountryOption(country.name(), country.label());
        }
    }

    public record SideResponse(Long id, String name, String kind, Country country, String countryLabel,
            String description, String colour, String icon, String assetFolder, Long themeId, Long gameId, Long scenarioId,
            Instant createdAt, Instant updatedAt) {

        public static SideResponse of(Side side) {
            Country country = side.getCountry();
            return new SideResponse(side.getId(), side.getName(), side.getKind(), country,
                    country == null ? null : country.label(), side.getDescription(), side.getColour(),
                    side.getIcon(), side.getAssetFolder(), side.getThemeId(), side.getGameId(), side.getScenarioId(),
                    side.getCreatedAt(), side.getUpdatedAt());
        }
    }
}
