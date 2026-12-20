package com.gis.warplan.service;

import java.util.ArrayList;
import java.util.List;

/**
 * 2D radar / SAGW footprints. Ranges are ground metres. Heights are metres AMSL.
 */
public final class CoverageMath {

    private static final double EARTH_M = 6371000d;
    private static final double EFFECTIVE_EARTH_M = EARTH_M * 4d / 3d;
    private static final int CIRCLE_STEPS = 72;
    private static final int BEARINGS = 120;

    private CoverageMath() {
    }

    public record LonLat(double lon, double lat) {
    }

    public static List<LonLat> circle(double latitude, double longitude, double rangeM) {
        List<LonLat> ring = new ArrayList<>(CIRCLE_STEPS + 1);
        for (int i = 0; i <= CIRCLE_STEPS; i++) {
            ring.add(destination(latitude, longitude, 360d * i / CIRCLE_STEPS, rangeM));
        }
        return ring;
    }

    public static List<LonLat> terrainRing(double latitude, double longitude, double rangeM, double observerAmsl,
            double targetAmsl, HeightGrid grid) {
        List<LonLat> ring = new ArrayList<>(BEARINGS + 1);
        double stepM = Math.max(40d, rangeM / 80d);
        for (int i = 0; i <= BEARINGS; i++) {
            double bearing = 360d * i / BEARINGS;
            double visible = visibleRange(latitude, longitude, bearing, rangeM, observerAmsl, targetAmsl, grid, stepM);
            ring.add(destination(latitude, longitude, bearing, visible));
        }
        return ring;
    }

    static double visibleRange(double latitude, double longitude, double bearing, double rangeM, double observerAmsl,
            double targetAmsl, HeightGrid grid, double stepM) {
        double lastVisible = 0d;
        double maxTerrainSlope = Double.NEGATIVE_INFINITY;
        for (double distance = stepM; distance <= rangeM + 0.001; distance += stepM) {
            double at = Math.min(distance, rangeM);
            LonLat point = destination(latitude, longitude, bearing, at);
            Double ground = grid.sample(point.lat(), point.lon());
            if (ground == null) {
                break;
            }
            double terrain = ground + curvatureDropM(at);
            double terrainSlope = (terrain - observerAmsl) / at;
            if (terrainSlope > maxTerrainSlope) {
                maxTerrainSlope = terrainSlope;
            }
            double targetSlope = (targetAmsl - observerAmsl) / at;
            if (targetSlope + 1e-12 >= maxTerrainSlope) {
                lastVisible = at;
            } else {
                break;
            }
            if (at >= rangeM) {
                break;
            }
        }
        return lastVisible;
    }

    public static LonLat destination(double latitude, double longitude, double bearingDeg, double distanceM) {
        double bearing = Math.toRadians(bearingDeg);
        double lat1 = Math.toRadians(latitude);
        double lon1 = Math.toRadians(longitude);
        double angular = distanceM / EARTH_M;
        double lat2 = Math.asin(Math.sin(lat1) * Math.cos(angular)
                + Math.cos(lat1) * Math.sin(angular) * Math.cos(bearing));
        double lon2 = lon1 + Math.atan2(Math.sin(bearing) * Math.sin(angular) * Math.cos(lat1),
                Math.cos(angular) - Math.sin(lat1) * Math.sin(lat2));
        return new LonLat(Math.toDegrees(lon2), Math.toDegrees(lat2));
    }

    static double curvatureDropM(double distanceM) {
        return (distanceM * distanceM) / (2d * EFFECTIVE_EARTH_M);
    }
}
