package com.gis.warplan.web;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.gis.warplan.domain.FunctionalityCodes;
import com.gis.warplan.domain.enums.EnumCatalog.AttrDef;
import com.gis.warplan.domain.enums.EnumCatalog.ListDef;
import com.gis.warplan.domain.enums.EnumEntities.LrvBase;
import com.gis.warplan.domain.enums.EnumEntities.LrvType;
import com.gis.warplan.domain.enums.EnumMutable;
import com.gis.warplan.security.UserPrincipal;
import com.gis.warplan.service.AccessService;
import com.gis.warplan.service.EnumCatalogService;
import com.gis.warplan.service.EnumCatalogService.Attrs;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Dropdown lists. Management needs MANAGE_ENUMS. Active choices are readable by any signed-in user.
 * Weapon-category lists may also be written by the matching Air, Land, or Naval permission.
 * Choices are keyed by numeric id and always sorted by label.
 */
@RestController
@RequestMapping("/api/v1/enums")
public class EnumController {

    private static final String AIR_WEAPON_CATEGORY = "air-weapon-category";
    private static final String AIR_WEAPON_TARGET = "air-weapon-target";
    private static final String LAND_WEAPON_CATEGORY = "land-weapon-category";
    private static final String NAVAL_WEAPON_CATEGORY = "naval-weapon-category";

    private final EnumCatalogService enums;
    private final AccessService access;

    public EnumController(EnumCatalogService enums, AccessService access) {
        this.enums = enums;
        this.access = access;
    }

    @GetMapping
    public List<EnumListResponse> lists() {
        access.requireFunctionality(FunctionalityCodes.MANAGE_ENUMS);
        return enums.lists().stream()
                .map(list -> new EnumListResponse(list.key(), list.label(), list.sideSpecific(), list.attrs()))
                .toList();
    }

    @GetMapping(params = "page")
    public PageResponse<EnumListResponse> listsPaged(
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_ENUMS);
        List<EnumListResponse> rows = new java.util.ArrayList<>(lists());
        rows.add(new EnumListResponse("unit-level-type", "Unit Level Type", false, List.of()));
        rows = rows.stream()
                .filter(row -> ListPaging.matches(q, row.label(), row.key()))
                .sorted(java.util.Comparator.comparing(EnumListResponse::label, String.CASE_INSENSITIVE_ORDER))
                .toList();
        return PageResponse.slice(rows, page, size);
    }

    @GetMapping("/{list}/choices")
    public List<EnumValueResponse> choices(@PathVariable String list, @RequestParam(required = false) Long sideId) {
        UserPrincipal principal = access.requirePrincipal();
        boolean manage = access.hasFunctionality(FunctionalityCodes.MANAGE_ENUMS);
        return enums.choices(enums.requireList(list), sideId, principal.roleIds(), manage).stream()
                .map(this::toResponse).toList();
    }

    @GetMapping(value = "/{list}/choices", params = "page")
    public PageResponse<EnumValueResponse> choicesPaged(
            @PathVariable String list,
            @RequestParam(required = false) Long sideId,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        List<EnumValueResponse> rows = choices(list, sideId).stream()
                .filter(row -> ListPaging.matches(q, row.label(), row.sideName()))
                .toList();
        return PageResponse.slice(rows, page, size);
    }

    @GetMapping("/{list}")
    public List<EnumValueResponse> list(@PathVariable String list) {
        requireEnumManage(list);
        return enums.list(enums.requireList(list)).stream().map(this::toResponse).toList();
    }

    @GetMapping(value = "/{list}", params = "page")
    public PageResponse<EnumValueResponse> listPaged(
            @PathVariable String list,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Long sideId,
            @RequestParam(required = false) Boolean active,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        List<EnumValueResponse> rows = list(list).stream()
                .filter(row -> sideId == null || sideId.equals(row.sideId()))
                .filter(row -> active == null || row.active() == active)
                .filter(row -> ListPaging.matches(q, row.label(), row.sideName()))
                .toList();
        return PageResponse.slice(rows, page, size);
    }

    @GetMapping("/{list}/{id}")
    public EnumValueResponse get(@PathVariable String list, @PathVariable Long id) {
        requireEnumManage(list);
        return toResponse(enums.get(enums.requireList(list), id));
    }

    @PostMapping("/{list}")
    public ResponseEntity<EnumValueResponse> create(@PathVariable String list, @Valid @RequestBody EnumWriteRequest request) {
        requireEnumManage(list);
        ListDef def = enums.requireList(list);
        EnumMutable created = enums.create(def, request.label(), request.active(), request.sideId(), attrsOf(request));
        return ResponseEntity.status(HttpStatus.CREATED).body(toResponse(created));
    }

    @PutMapping("/{list}/{id}")
    public EnumValueResponse update(@PathVariable String list, @PathVariable Long id,
            @Valid @RequestBody EnumWriteRequest request) {
        requireEnumManage(list);
        ListDef def = enums.requireList(list);
        return toResponse(enums.update(def, id, request.label(), request.active(), request.sideId(), attrsOf(request)));
    }

    /** MANAGE_ENUMS, or the service permission for that weapon-category list. */
    private void requireEnumManage(String list) {
        if (AIR_WEAPON_CATEGORY.equals(list) || AIR_WEAPON_TARGET.equals(list)) {
            access.requireAnyFunctionality(FunctionalityCodes.MANAGE_ENUMS, FunctionalityCodes.MANAGE_AIR);
            return;
        }
        if (LAND_WEAPON_CATEGORY.equals(list)) {
            access.requireAnyFunctionality(FunctionalityCodes.MANAGE_ENUMS, FunctionalityCodes.MANAGE_LAND);
            return;
        }
        if (NAVAL_WEAPON_CATEGORY.equals(list)) {
            access.requireAnyFunctionality(FunctionalityCodes.MANAGE_ENUMS, FunctionalityCodes.MANAGE_NAVAL);
            return;
        }
        access.requireFunctionality(FunctionalityCodes.MANAGE_ENUMS);
    }

    public record EnumListResponse(String key, String label, boolean sideSpecific, List<AttrDef> attributes) {
    }

    public record EnumWriteRequest(
            @NotBlank @Size(max = 120) String label,
            @NotNull Boolean active,
            Long sideId,
            List<Long> allowedRoleIds,
            Double latitude,
            Double longitude) {
    }

    /** Extras are null when the list does not use them. */
    public record EnumValueResponse(Long id, String label, boolean active, Long sideId, String sideName,
            List<Long> allowedRoleIds, Double latitude, Double longitude) {
    }

    private Attrs attrsOf(EnumWriteRequest request) {
        return new Attrs(request.allowedRoleIds(), request.latitude(), request.longitude());
    }

    private EnumValueResponse toResponse(EnumMutable row) {
        List<Long> allowedRoleIds = null;
        Double latitude = null;
        Double longitude = null;
        if (row instanceof LrvType type) {
            allowedRoleIds = type.getAllowedRoleIds() == null ? List.of() : type.getAllowedRoleIds();
        } else if (row instanceof LrvBase base) {
            latitude = base.getLatitude();
            longitude = base.getLongitude();
        }
        return new EnumValueResponse(row.getId(), row.getLabel(), row.isActive(), row.getSideId(),
                enums.sideName(row.getSideId()), allowedRoleIds, latitude, longitude);
    }
}
