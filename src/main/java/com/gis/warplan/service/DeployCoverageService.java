package com.gis.warplan.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.gis.warplan.domain.FunctionalityCodes;
import com.gis.warplan.domain.MapViewDefaults;
import com.gis.warplan.domain.StandardOrbat;
import com.gis.warplan.repository.StandardOrbatRepository;
import com.gis.warplan.web.BadRequestException;
import com.gis.warplan.web.NotFoundException;

/**
 * Preview coverage for one radar or SAGW site. Nothing is stored.
 */
@Service
public class DeployCoverageService {

    private final AccessService access;
    private final StandardOrbatRepository orbats;
    private final MapCatalogService catalog;
    private final DemLayerService dem;
    private final MapElevationService elevation;
    private final GisServerLookup servers;

    public DeployCoverageService(AccessService access, StandardOrbatRepository orbats, MapCatalogService catalog,
            DemLayerService dem, MapElevationService elevation, GisServerLookup servers) {
        this.access = access;
        this.orbats = orbats;
        this.catalog = catalog;
        this.dem = dem;
        this.elevation = elevation;
        this.servers = servers;
    }

    public record CoverageRequest(String kind, Long sideId, String catalogueId, Double latitude, Double longitude,
            Long demLayerId) {
    }

    @Transactional(readOnly = true)
    public Map<String, Object> preview(CoverageRequest request) {
        access.requireFunctionality(FunctionalityCodes.DEPLOY_RADAR_SAGW);
        if (request == null) {
            throw new BadRequestException("Deploy request is required.");
        }
        String kind = request.kind() == null ? "" : request.kind().trim().toLowerCase();
        if (!"radar".equals(kind) && !"sagw".equals(kind)) {
            throw new BadRequestException("Kind must be radar or sagw.");
        }
        if (request.sideId() == null) {
            throw new BadRequestException("Side is required.");
        }
        if (request.catalogueId() == null || request.catalogueId().isBlank()) {
            throw new BadRequestException("Catalogue row is required.");
        }
        requireCoord(request.latitude(), request.longitude());
        Map<String, Object> row = catalogueRow(request.sideId(), kind, request.catalogueId());
        double antenna = number(row.get("antennaHeightM"), 0d);
        MapViewDefaults view = catalog.getViewDefaults();
        Long demLayerId = request.demLayerId() != null ? request.demLayerId() : view.getElevationLayerId();
        String mode = "circle";
        String terrainNote = "No DEM layer is selected. Coverage is drawn as a circle.";
        HeightGrid grid = null;
        Double siteGround = null;
        if (demLayerId != null) {
            DemLayerService.Verification check = dem.verify(demLayerId);
            if (!check.ok()) {
                terrainNote = check.message() + " Coverage is drawn as a circle.";
            } else {
                double maxRange = maxRange(kind, row);
                grid = dem.readGrid(demLayerId, request.latitude(), request.longitude(), maxRange);
                siteGround = siteHeight(demLayerId, request.latitude(), request.longitude(), view);
                if (grid == null || siteGround == null) {
                    terrainNote = "The DEM height grid could not be read. Coverage is drawn as a circle.";
                    grid = null;
                } else {
                    mode = "terrain";
                    terrainNote = "Filled coverage is the deployed platter clipped by DEM terrain. The dashed outline is the coverage with no terrain.";
                }
            }
        }

        List<Map<String, Object>> rings = new ArrayList<>();
        List<Map<String, Object>> clearRings = new ArrayList<>();
        if ("radar".equals(kind)) {
            Double maxRange = optional(row.get("maxRangeM"));
            if (maxRange == null || maxRange <= 0) {
                throw new BadRequestException("This radar has no Max Range.");
            }
            rings.add(ring("maxRange", "Max Range", maxRange, request, antenna, siteGround, grid, mode));
            clearRings.add(ring("maxRange", "Max Range", maxRange, request, antenna, siteGround, null, "circle"));
        } else {
            addSagwRing(rings, row, "detectionRangeM", "detection", "Detection Range", request, antenna, siteGround, grid,
                    mode);
            addSagwRing(rings, row, "engageRangeM", "engage", "Engagement Range", request, antenna, siteGround, grid,
                    mode);
            addSagwRing(rings, row, "killRangeM", "kill", "Kill Range", request, antenna, siteGround, grid, mode);
            addSagwRing(clearRings, row, "detectionRangeM", "detection", "Detection Range", request, antenna, siteGround,
                    null, "circle");
            addSagwRing(clearRings, row, "engageRangeM", "engage", "Engagement Range", request, antenna, siteGround, null,
                    "circle");
            addSagwRing(clearRings, row, "killRangeM", "kill", "Kill Range", request, antenna, siteGround, null, "circle");
            if (rings.isEmpty()) {
                throw new BadRequestException("This SAGW has no Detection, Engagement, or Kill Range.");
            }
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("kind", kind);
        body.put("sideId", request.sideId());
        body.put("catalogueId", request.catalogueId());
        body.put("name", row.get("name"));
        body.put("latitude", request.latitude());
        body.put("longitude", request.longitude());
        body.put("antennaHeightM", antenna);
        if (siteGround != null) {
            body.put("antennaAmslM", siteGround + antenna);
        }
        body.put("siteGroundM", siteGround);
        body.put("demLayerId", demLayerId);
        body.put("mode", mode);
        body.put("terrainNote", terrainNote);
        body.put("rings", rings);
        body.put("clearRings", clearRings);
        return body;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> catalogues(Long sideId) {
        access.requireFunctionality(FunctionalityCodes.DEPLOY_RADAR_SAGW);
        if (sideId == null) {
            throw new BadRequestException("Side is required.");
        }
        Map<String, Object> misc = miscOf(sideId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("radars", listOf(misc.get("radars")));
        body.put("sagw", listOf(misc.get("sagw")));
        return body;
    }

    private void addSagwRing(List<Map<String, Object>> rings, Map<String, Object> row, String field, String id,
            String label, CoverageRequest request, double antenna, Double siteGround, HeightGrid grid, String mode) {
        Double range = optional(row.get(field));
        if (range == null || range <= 0) {
            return;
        }
        rings.add(ring(id, label, range, request, antenna, siteGround, grid, mode));
    }

    private Map<String, Object> ring(String id, String label, double rangeM, CoverageRequest request, double antenna,
            Double siteGround, HeightGrid grid, String mode) {
        List<CoverageMath.LonLat> polygon;
        if ("terrain".equals(mode) && grid != null && siteGround != null) {
            double antennaAmsl = siteGround + antenna;
            polygon = CoverageMath.terrainRing(request.latitude(), request.longitude(), rangeM, antennaAmsl,
                    antennaAmsl, grid);
        } else {
            polygon = CoverageMath.circle(request.latitude(), request.longitude(), rangeM);
        }
        List<Map<String, Double>> points = new ArrayList<>();
        for (CoverageMath.LonLat point : polygon) {
            points.add(Map.of("lon", point.lon(), "lat", point.lat()));
        }
        Map<String, Object> ring = new LinkedHashMap<>();
        ring.put("id", id);
        ring.put("label", label);
        ring.put("rangeM", rangeM);
        ring.put("polygon", points);
        return ring;
    }

    private Map<String, Object> catalogueRow(Long sideId, String kind, String catalogueId) {
        Map<String, Object> misc = miscOf(sideId);
        String key = "radar".equals(kind) ? "radars" : "sagw";
        for (Map<String, Object> row : listOf(misc.get(key))) {
            if (catalogueId.equals(String.valueOf(row.get("id")))) {
                return row;
            }
        }
        throw new NotFoundException("Catalogue row not found.");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> miscOf(Long sideId) {
        List<StandardOrbat> rows = orbats.findBySideId(sideId);
        if (rows.isEmpty()) {
            throw new NotFoundException("Standard ORBAT not found.");
        }
        Map<String, Object> metadata = rows.get(0).getMetadata();
        if (metadata == null) {
            return Map.of();
        }
        Object std = metadata.get("std");
        if (!(std instanceof Map<?, ?> stdMap)) {
            return Map.of();
        }
        Object misc = stdMap.get("misc");
        if (!(misc instanceof Map<?, ?> miscMap)) {
            return Map.of();
        }
        return (Map<String, Object>) miscMap;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listOf(Object raw) {
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                rows.add((Map<String, Object>) map);
            }
        }
        return rows;
    }

    private Double siteHeight(Long layerId, double latitude, double longitude, MapViewDefaults view) {
        var layer = catalog.getLayer(layerId);
        var server = servers.server(layer.getGisServerId());
        return MapElevationService.heightMeters(elevation.sampleLayer(layer, server, latitude, longitude,
                view.getElevationAttribute(), view.isElevationPositiveUp()));
    }

    private static double maxRange(String kind, Map<String, Object> row) {
        if ("radar".equals(kind)) {
            Double range = optional(row.get("maxRangeM"));
            return range == null ? 0d : range;
        }
        double max = 0d;
        for (String field : List.of("detectionRangeM", "engageRangeM", "killRangeM")) {
            Double range = optional(row.get(field));
            if (range != null && range > max) {
                max = range;
            }
        }
        return max;
    }

    private static void requireCoord(Double latitude, Double longitude) {
        if (latitude == null || longitude == null || latitude < -90 || latitude > 90 || longitude < -180
                || longitude > 180) {
            throw new BadRequestException("Latitude and longitude are required.");
        }
    }

    private static Double optional(Object raw) {
        if (raw == null || String.valueOf(raw).isBlank()) {
            return null;
        }
        if (raw instanceof Number number) {
            return number.doubleValue();
        }
        try {
            return Double.valueOf(String.valueOf(raw));
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static double number(Object raw, double fallback) {
        Double value = optional(raw);
        return value == null ? fallback : value;
    }
}
