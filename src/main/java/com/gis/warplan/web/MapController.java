package com.gis.warplan.web;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.context.request.WebRequest;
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
import com.gis.warplan.domain.GisServer;
import com.gis.warplan.domain.MapLayer;
import com.gis.warplan.domain.MapViewDefaults;
import com.gis.warplan.service.AccessService;
import com.gis.warplan.service.DemLayerService;
import com.gis.warplan.service.MapCatalogService;
import com.gis.warplan.service.MapElevationService;
import com.gis.warplan.service.MapLayerGroupService;
import com.gis.warplan.service.MapCatalogService.MapConfigSnapshot;
import com.gis.warplan.service.TerrainAnalysisService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Signed-in users can read the map catalog used to build the picture.
 * Changes need MANAGE_MAP. REST credentials are never returned.
 */
@RestController
@RequestMapping("/api/v1/map")
public class MapController {

    private final MapCatalogService catalog;
    private final MapElevationService elevation;
    private final MapLayerGroupService groups;
    private final AccessService access;
    private final com.gis.warplan.service.GeoServerConnectionService geoConnections;
    private final DemLayerService dem;
    private final TerrainAnalysisService terrain;

    public MapController(MapCatalogService catalog, MapElevationService elevation, MapLayerGroupService groups,
            AccessService access, com.gis.warplan.service.GeoServerConnectionService geoConnections,
            DemLayerService dem, TerrainAnalysisService terrain) {
        this.catalog = catalog;
        this.elevation = elevation;
        this.groups = groups;
        this.access = access;
        this.geoConnections = geoConnections;
        this.dem = dem;
        this.terrain = terrain;
    }

    @GetMapping("/config")
    public ResponseEntity<MapConfigResponse> config(WebRequest request) {
        access.requireFunctionality(FunctionalityCodes.MAP_VIEW);
        Long sideId = access.isAdministrator() ? null : access.homeSideId();
        MapConfigSnapshot snapshot = catalog.config(sideId);
        String etag = catalog.configETag(snapshot);
        if (request.checkNotModified(etag)) {
            return null;
        }
        return ResponseEntity.ok().eTag(etag).body(MapConfigResponse.of(snapshot, catalog));
    }

    @GetMapping("/servers")
    public List<GisServerResponse> listServers() {
        access.requireFunctionality(FunctionalityCodes.MANAGE_MAP);
        return catalog.listServers().stream().map(GisServerResponse::of).toList();
    }

    @GetMapping(value = "/servers", params = "page")
    public PageResponse<GisServerResponse> listServersPaged(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Boolean enabled,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_MAP);
        List<GisServerResponse> rows = catalog.listServers().stream()
                .map(GisServerResponse::of)
                .filter(row -> enabled == null || row.enabled() == enabled)
                .filter(row -> ListPaging.matches(q, row.name(), row.code(), row.wmsUrl()))
                .toList();
        return PageResponse.slice(rows, page, size);
    }

    @PostMapping("/servers")
    public ResponseEntity<GisServerResponse> createServer(@Valid @RequestBody GisServerRequest request) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_MAP);
        GisServer server = catalog.createServer(request.code(), request.name(), request.wmsUrl(), request.wmtsUrl(),
                request.wfsUrl(), request.restUrl(), request.workspaceDefault(), request.enabled(), request.defaultServer(),
                request.restUsername(), request.restPassword());
        return ResponseEntity.status(HttpStatus.CREATED).body(GisServerResponse.of(server));
    }

    @PutMapping("/servers/{id}")
    public GisServerResponse updateServer(@PathVariable Long id, @Valid @RequestBody GisServerRequest request) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_MAP);
        return GisServerResponse.of(catalog.updateServer(id, request.code(), request.name(), request.wmsUrl(),
                request.wmtsUrl(), request.wfsUrl(), request.restUrl(), request.workspaceDefault(), request.enabled(),
                request.defaultServer(), request.restUsername(), request.restPassword()));
    }

    @PostMapping("/servers/{id}/test-connection")
    public java.util.Map<String, Object> testConnection(@PathVariable Long id) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_MAP);
        return geoConnections.testConnection(id);
    }

    @DeleteMapping("/servers/{id}")
    public ResponseEntity<Void> deleteServer(@PathVariable Long id) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_MAP);
        catalog.deleteServer(id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/layers")
    public List<MapLayerResponse> listLayers() {
        access.requireFunctionality(FunctionalityCodes.MANAGE_MAP);
        return catalog.listLayers().stream().map(this::layerResponse).toList();
    }

    @GetMapping(value = "/layers", params = "page")
    public PageResponse<MapLayerResponse> listLayersPaged(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String groupName,
            @RequestParam(required = false) Boolean active,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_MAP);
        List<MapLayerResponse> rows = catalog.listLayers().stream()
                .map(this::layerResponse)
                .filter(row -> active == null || row.active() == active)
                .filter(row -> groupName == null || groupName.isBlank()
                        || groupName.equalsIgnoreCase(row.groupName() == null ? "" : row.groupName()))
                .filter(row -> ListPaging.matches(q, row.label(), row.code(), row.groupName(), row.wmsLayers()))
                .toList();
        return PageResponse.slice(rows, page, size);
    }

    @PostMapping("/layers")
    public ResponseEntity<MapLayerResponse> createLayer(@Valid @RequestBody MapLayerRequest request) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_MAP);
        validateFootprint(request);
        MapLayer layer = catalog.createLayer(request.gisServerId(), request.code(), request.label(),
                request.groupName(), request.wmsLayers(), request.format(), request.transparent(), request.baseLayer(),
                request.sortOrder(), request.defaultVisible(), request.defaultOpacity(), request.minZoom(),
                request.maxZoom(), request.cqlFilter(), request.attribution(), request.active(), request.sideIds(),
                request.viewParams());
        layer = catalog.saveFootprint(layer, request.footprintEnabled(), request.footprintMinZoom(),
                request.footprintMaxZoom(), request.footprintIcon(), request.footprintPoints());
        return ResponseEntity.status(HttpStatus.CREATED).body(layerResponse(layer));
    }

    @PutMapping("/layers/{id}")
    public MapLayerResponse updateLayer(@PathVariable Long id, @Valid @RequestBody MapLayerRequest request) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_MAP);
        validateFootprint(request);
        MapLayer layer = catalog.updateLayer(id, request.gisServerId(), request.code(), request.label(),
                request.groupName(), request.wmsLayers(), request.format(), request.transparent(), request.baseLayer(),
                request.sortOrder(), request.defaultVisible(), request.defaultOpacity(), request.minZoom(),
                request.maxZoom(), request.cqlFilter(), request.attribution(), request.active(), request.sideIds(),
                request.viewParams());
        return layerResponse(catalog.saveFootprint(layer, request.footprintEnabled(), request.footprintMinZoom(),
                request.footprintMaxZoom(), request.footprintIcon(), request.footprintPoints()));
    }

    private MapLayerResponse layerResponse(MapLayer layer) {
        return MapLayerResponse.of(layer, catalog.readPoints(layer));
    }

    private void validateFootprint(MapLayerRequest request) {
        catalog.validateFootprint(request.footprintEnabled(), request.minZoom(), request.footprintMinZoom(),
                request.footprintPoints());
    }

    @DeleteMapping("/layers/{id}")
    public ResponseEntity<Void> deleteLayer(@PathVariable Long id) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_MAP);
        catalog.deleteLayer(id);
        return ResponseEntity.noContent().build();
    }

    /** Lists are top-first: the first id draws on top. */
    @PostMapping("/draw-order")
    public ResponseEntity<Void> saveDrawOrder(@RequestBody DrawOrderRequest request) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_MAP);
        catalog.saveDrawOrder(request.groupIds(), request.layerIds());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/layers/bulk-update")
    public Map<String, Object> bulkUpdateLayers(@Valid @RequestBody BulkLayerUpdateRequest request) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_MAP);
        int updated = catalog.bulkUpdateLayers(request.ids(), request.transparent(), request.baseLayer(),
                request.defaultVisible(), request.active(), request.setGroupName(), request.groupName());
        return Map.of("updated", updated);
    }

    @PostMapping("/layers/place-in-group")
    public Map<String, Object> placeInGroup(@Valid @RequestBody PlaceInGroupRequest request) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_MAP);
        return groups.placeLayersInGroup(request.ids(), request.groupName(), Boolean.TRUE.equals(request.syncToGeoServer()));
    }

    @PostMapping("/layers/bulk-delete")
    public Map<String, Object> bulkDeleteLayers(@Valid @RequestBody BulkLayerIdsRequest request) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_MAP);
        int deleted = catalog.bulkDeleteLayers(request.ids());
        return Map.of("deleted", deleted);
    }

    @GetMapping("/elevation")
    public ElevationResponse elevation(@RequestParam("latitude") double latitude, @RequestParam("longitude") double longitude) {
        access.requireFunctionality(FunctionalityCodes.MAP_VIEW);
        MapElevationService.Sample sample = elevation.read(latitude, longitude);
        return new ElevationResponse(sample.meters(), sample.kind());
    }

    /** Min and max height inside a drawn area. Ring points are longitude, latitude. */
    @PostMapping("/elevation/area")
    public TerrainAnalysisService.AreaHeight elevationArea(@RequestBody AreaHeightRequest request) {
        access.requireFunctionality(FunctionalityCodes.MAP_VIEW);
        return terrain.area(request == null ? null : request.ring());
    }

    /** Height profile between two points. */
    @PostMapping("/elevation/profile")
    public TerrainAnalysisService.HeightProfile elevationProfile(@RequestBody ProfileRequest request) {
        access.requireFunctionality(FunctionalityCodes.MAP_VIEW);
        if (request == null) {
            throw new BadRequestException("Choose the two ends of the profile.");
        }
        return terrain.profile(request.fromLatitude(), request.fromLongitude(), request.toLatitude(), request.toLongitude());
    }

    public record AreaHeightRequest(List<double[]> ring) {
    }

    public record ProfileRequest(double fromLatitude, double fromLongitude, double toLatitude, double toLongitude) {
    }

    @GetMapping("/dem-layers")
    public List<Map<String, Object>> demLayers() {
        access.requireAnyFunctionality(FunctionalityCodes.DEPLOY_RADAR_SAGW, FunctionalityCodes.MANAGE_MAP);
        return dem.listVerified();
    }

    @PostMapping("/layers/{id}/verify-dem")
    public DemLayerService.Verification verifyDem(@PathVariable Long id) {
        access.requireAnyFunctionality(FunctionalityCodes.DEPLOY_RADAR_SAGW, FunctionalityCodes.MANAGE_MAP);
        return dem.verify(id);
    }

    @GetMapping("/view-defaults")
    public MapViewDefaultsResponse getViewDefaults() {
        access.requireFunctionality(FunctionalityCodes.MANAGE_MAP);
        return MapViewDefaultsResponse.of(catalog.getViewDefaults());
    }

    @PutMapping("/view-defaults")
    public MapViewDefaultsResponse updateViewDefaults(@Valid @RequestBody MapViewDefaultsRequest request) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_MAP);
        if (request.elevationLayerId() != null) {
            dem.requireDem(request.elevationLayerId());
        }
        return MapViewDefaultsResponse.of(catalog.updateViewDefaults(request.centerLon(), request.centerLat(),
                request.zoom(), request.minZoom(), request.maxZoom(), request.defaultGisServerId(), request.dataCrs(),
                request.viewCrs(), request.elevationLayerId(), request.elevationAttribute(), request.elevationPositiveUp()));
    }

    public record GisServerRequest(
            @NotBlank @Size(max = 64) String code,
            @NotBlank @Size(max = 120) String name,
            @NotBlank @Size(max = 500) String wmsUrl,
            @Size(max = 500) String wmtsUrl,
            @Size(max = 500) String wfsUrl,
            @Size(max = 500) String restUrl,
            @Size(max = 120) String workspaceDefault,
            Boolean enabled,
            Boolean defaultServer,
            @Size(max = 120) String restUsername,
            @Size(max = 500) String restPassword) {
    }

    public record MapLayerRequest(
            @NotNull Long gisServerId,
            @NotBlank @Size(max = 64) String code,
            @NotBlank @Size(max = 120) String label,
            @Size(max = 80) String groupName,
            @NotBlank @Size(max = 255) String wmsLayers,
            @Size(max = 64) String format,
            Boolean transparent,
            Boolean baseLayer,
            Integer sortOrder,
            Boolean defaultVisible,
            BigDecimal defaultOpacity,
            Integer minZoom,
            Integer maxZoom,
            @Size(max = 500) String cqlFilter,
            @Size(max = 500) String viewParams,
            @Size(max = 255) String sideIds,
            @Size(max = 255) String attribution,
            Boolean active,
            Boolean footprintEnabled,
            Integer footprintMinZoom,
            Integer footprintMaxZoom,
            @Size(max = 255) String footprintIcon,
            List<Map<String, Double>> footprintPoints) {
    }

    public record MapViewDefaultsRequest(
            Double centerLon,
            Double centerLat,
            Integer zoom,
            Integer minZoom,
            Integer maxZoom,
            Long defaultGisServerId,
            @Size(max = 32) String dataCrs,
            @Size(max = 32) String viewCrs,
            Long elevationLayerId,
            @Size(max = 80) String elevationAttribute,
            Boolean elevationPositiveUp) {
    }

    public record ElevationResponse(Double meters, String kind) {
    }

    public record GroupMemberResponse(Long id, String code, String label, String wmsLayers, int sortOrder,
            String styleName, boolean defaultVisible, BigDecimal defaultOpacity, boolean transparent, boolean baseLayer,
            Integer minZoom, Integer maxZoom, String cqlFilter, String viewParams, String sideIds,
            boolean footprintEnabled, Integer footprintMinZoom,
            Integer footprintMaxZoom, String footprintIcon, List<Map<String, Double>> footprintPoints) {
        static GroupMemberResponse of(MapCatalogService.GroupMemberConfig member) {
            return new GroupMemberResponse(member.id(), member.code(), member.label(), member.wmsLayers(),
                    member.sortOrder(), member.styleName(), member.defaultVisible(), member.defaultOpacity(),
                    member.transparent(), member.baseLayer(), member.minZoom(), member.maxZoom(),
                    member.cqlFilter(), member.viewParams(), member.sideIds(),
                    member.footprintEnabled(), member.footprintMinZoom(), member.footprintMaxZoom(),
                    member.footprintIcon(), member.footprintPoints() == null ? List.of() : member.footprintPoints());
        }
    }

    public record GroupResponse(Long id, String code, String label, String wmsLayers, int sortOrder,
            boolean defaultVisible, boolean transparent, boolean baseLayer, String sideIds,
            List<GroupMemberResponse> members) {
        static GroupResponse of(MapCatalogService.GroupConfig group) {
            return new GroupResponse(group.id(), group.code(), group.label(), group.wmsLayers(), group.sortOrder(),
                    group.defaultVisible(), group.transparent(), group.baseLayer(), group.sideIds(),
                    group.members().stream().map(GroupMemberResponse::of).toList());
        }
    }

    public record MapConfigResponse(GisServerPublic server, List<MapLayerResponse> layers, MapViewDefaultsResponse view,
            List<GroupResponse> groups) {
        static MapConfigResponse of(MapConfigSnapshot snapshot, MapCatalogService catalog) {
            return new MapConfigResponse(
                    snapshot.server() == null ? null : GisServerPublic.of(snapshot.server()),
                    snapshot.layers().stream().map((layer) -> MapLayerResponse.of(layer, catalog.readPoints(layer)))
                            .toList(),
                    snapshot.view() == null ? null : MapViewDefaultsResponse.of(snapshot.view()),
                    snapshot.groups() == null ? List.of()
                            : snapshot.groups().stream().map(GroupResponse::of).toList());
        }
    }

    public record GisServerPublic(Long id, String code, String name, String wmsUrl, String wmtsUrl, String wfsUrl,
            String workspaceDefault, boolean enabled, boolean defaultServer) {
        static GisServerPublic of(GisServer server) {
            return new GisServerPublic(server.getId(), server.getCode(), server.getName(), server.getWmsUrl(),
                    server.getWmtsUrl(), server.getWfsUrl(), server.getWorkspaceDefault(), server.isEnabled(),
                    server.isDefaultServer());
        }
    }

    public record GisServerResponse(Long id, String code, String name, String wmsUrl, String wmtsUrl, String wfsUrl, String restUrl,
            String restUsername, boolean restConfigured, String workspaceDefault, boolean enabled, boolean defaultServer,
            Instant createdAt, Instant updatedAt) {
        static GisServerResponse of(GisServer server) {
            return new GisServerResponse(server.getId(), server.getCode(), server.getName(), server.getWmsUrl(),
                    server.getWmtsUrl(),
                    server.getWfsUrl(), server.getRestUrl(), server.getRestUsername(),
                    MapCatalogService.restConfigured(server), server.getWorkspaceDefault(), server.isEnabled(),
                    server.isDefaultServer(), server.getCreatedAt(), server.getUpdatedAt());
        }
    }

    public record MapLayerResponse(Long id, Long gisServerId, String code, String label, String groupName,
            String wmsLayers, String format, boolean transparent, boolean baseLayer, int sortOrder,
            boolean defaultVisible, BigDecimal defaultOpacity, Integer minZoom, Integer maxZoom, String cqlFilter,
            String viewParams, String sideIds, String attribution, boolean active, boolean footprintEnabled,
            Integer footprintMinZoom,
            Integer footprintMaxZoom, String footprintIcon, List<Map<String, Double>> footprintPoints,
            Instant createdAt, Instant updatedAt) {
        static MapLayerResponse of(MapLayer layer, List<Map<String, Double>> footprintPoints) {
            return new MapLayerResponse(layer.getId(), layer.getGisServerId(), layer.getCode(), layer.getLabel(),
                    layer.getGroupName(), layer.getWmsLayers(), layer.getFormat(), layer.isTransparent(),
                    layer.isBaseLayer(), layer.getSortOrder(), layer.isDefaultVisible(), layer.getDefaultOpacity(),
                    layer.getMinZoom(), layer.getMaxZoom(), layer.getCqlFilter(), layer.getViewParams(),
                    layer.getSideIds(), layer.getAttribution(),
                    layer.isActive(), layer.isFootprintEnabled(), layer.getFootprintMinZoom(),
                    layer.getFootprintMaxZoom(), layer.getFootprintIcon(),
                    footprintPoints == null ? List.of() : footprintPoints, layer.getCreatedAt(), layer.getUpdatedAt());
        }
    }

    public record BulkLayerIdsRequest(@NotEmpty List<Long> ids) {
    }

    public record DrawOrderRequest(List<Long> groupIds, List<Long> layerIds) {
    }

    public record PlaceInGroupRequest(@NotEmpty List<Long> ids, @NotBlank @Size(max = 120) String groupName,
            Boolean syncToGeoServer) {
    }

    /**
     * Only common/shared fields. Null means leave unchanged.
     * {@code setGroupName=true} applies {@code groupName} (blank clears the group).
     */
    public record BulkLayerUpdateRequest(@NotEmpty List<Long> ids, Boolean transparent, Boolean baseLayer,
            Boolean defaultVisible, Boolean active, Boolean setGroupName, @Size(max = 80) String groupName) {
    }

    public record MapViewDefaultsResponse(Long id, double centerLon, double centerLat, int zoom, int minZoom,
            int maxZoom, Long defaultGisServerId, String dataCrs, String viewCrs, Long elevationLayerId,
            String elevationAttribute, boolean elevationPositiveUp, Instant createdAt, Instant updatedAt) {
        static MapViewDefaultsResponse of(MapViewDefaults view) {
            Instant now = Instant.now();
            return new MapViewDefaultsResponse(view.getId(), view.getCenterLon(), view.getCenterLat(), view.getZoom(),
                    view.getMinZoom(), view.getMaxZoom(), view.getDefaultGisServerId(),
                    view.getDataCrs() == null || view.getDataCrs().isBlank() ? "EPSG:4326" : view.getDataCrs(),
                    view.getViewCrs() == null || view.getViewCrs().isBlank() ? "EPSG:3857" : view.getViewCrs(),
                    view.getElevationLayerId(), view.getElevationAttribute(), view.isElevationPositiveUp(),
                    view.getCreatedAt() == null ? now : view.getCreatedAt(),
                    view.getUpdatedAt() == null ? now : view.getUpdatedAt());
        }
    }
}
