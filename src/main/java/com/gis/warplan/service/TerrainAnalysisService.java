package com.gis.warplan.service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.springframework.stereotype.Service;

import com.gis.warplan.web.BadRequestException;

/**
 * Samples the configured elevation layer across a drawn area or along a line.
 * Heights are metres, with ocean depth stored as a negative height.
 */
@Service
public class TerrainAnalysisService {

    private static final int AREA_GRID = 8;
    private static final int PROFILE_SAMPLES = 48;
    private static final int WORKERS = 6;

    private final MapElevationService elevation;

    public TerrainAnalysisService(MapElevationService elevation) {
        this.elevation = elevation;
    }

    public record HeightPoint(double latitude, double longitude, Double heightM, double distanceM) {
    }

    public record AreaHeight(Double minM, Double maxM, int samples, List<HeightPoint> extremes) {
    }

    public record HeightProfile(List<HeightPoint> points, Double minM, Double maxM, double lengthM) {
    }

    public AreaHeight area(List<double[]> ring) {
        List<double[]> polygon = closedRing(ring);
        MapElevationService.LayerContext context = requireLayer();
        double west = polygon.stream().mapToDouble(point -> point[0]).min().orElse(0);
        double east = polygon.stream().mapToDouble(point -> point[0]).max().orElse(0);
        double south = polygon.stream().mapToDouble(point -> point[1]).min().orElse(0);
        double north = polygon.stream().mapToDouble(point -> point[1]).max().orElse(0);
        List<double[]> samples = new ArrayList<>();
        for (double[] vertex : polygon) {
            samples.add(vertex);
        }
        for (int row = 0; row <= AREA_GRID; row += 1) {
            double lat = south + (north - south) * row / AREA_GRID;
            for (int col = 0; col <= AREA_GRID; col += 1) {
                double lon = west + (east - west) * col / AREA_GRID;
                if (inside(polygon, lon, lat)) {
                    samples.add(new double[] { lon, lat });
                }
            }
        }
        List<HeightPoint> readings = sampleAll(context, samples);
        HeightPoint min = null;
        HeightPoint max = null;
        for (HeightPoint point : readings) {
            if (point.heightM() == null) {
                continue;
            }
            if (min == null || point.heightM() < min.heightM()) {
                min = point;
            }
            if (max == null || point.heightM() > max.heightM()) {
                max = point;
            }
        }
        if (min == null || max == null) {
            throw new BadRequestException("The elevation layer returned no height in that area.");
        }
        long counted = readings.stream().filter(point -> point.heightM() != null).count();
        return new AreaHeight(min.heightM(), max.heightM(), (int) counted, List.of(min, max));
    }

    public HeightProfile profile(double fromLat, double fromLon, double toLat, double toLon) {
        requirePoint(fromLat, fromLon);
        requirePoint(toLat, toLon);
        MapElevationService.LayerContext context = requireLayer();
        List<double[]> samples = new ArrayList<>();
        for (int index = 0; index < PROFILE_SAMPLES; index += 1) {
            double t = index / (double) (PROFILE_SAMPLES - 1);
            samples.add(new double[] {
                    fromLon + (toLon - fromLon) * t,
                    fromLat + (toLat - fromLat) * t
            });
        }
        List<HeightPoint> raw = sampleAll(context, samples);
        List<HeightPoint> points = new ArrayList<>();
        double length = 0;
        Double previousLat = null;
        Double previousLon = null;
        Double min = null;
        Double max = null;
        for (HeightPoint point : raw) {
            if (previousLat != null) {
                length += haversine(previousLat, previousLon, point.latitude(), point.longitude());
            }
            points.add(new HeightPoint(point.latitude(), point.longitude(), point.heightM(), length));
            previousLat = point.latitude();
            previousLon = point.longitude();
            if (point.heightM() == null) {
                continue;
            }
            min = min == null ? point.heightM() : Math.min(min, point.heightM());
            max = max == null ? point.heightM() : Math.max(max, point.heightM());
        }
        if (min == null || max == null) {
            throw new BadRequestException("The elevation layer returned no height along that line.");
        }
        return new HeightProfile(points, min, max, length);
    }

    private MapElevationService.LayerContext requireLayer() {
        MapElevationService.LayerContext context = elevation.configured();
        if (context == null) {
            throw new BadRequestException("Choose an elevation layer in map settings before running terrain analysis.");
        }
        return context;
    }

    private List<HeightPoint> sampleAll(MapElevationService.LayerContext context, List<double[]> samples) {
        ExecutorService pool = Executors.newFixedThreadPool(WORKERS);
        try {
            List<Callable<HeightPoint>> tasks = samples.stream()
                    .map(sample -> (Callable<HeightPoint>) () -> new HeightPoint(
                            sample[1],
                            sample[0],
                            elevation.heightMeters(context, sample[1], sample[0]),
                            0))
                    .toList();
            List<Future<HeightPoint>> futures = pool.invokeAll(tasks, 45, TimeUnit.SECONDS);
            List<HeightPoint> readings = new ArrayList<>();
            for (Future<HeightPoint> future : futures) {
                if (future.isCancelled()) {
                    readings.add(new HeightPoint(0, 0, null, 0));
                    continue;
                }
                readings.add(future.get());
            }
            return readings;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new BadRequestException("Terrain analysis was interrupted.");
        } catch (Exception exception) {
            throw new BadRequestException("Terrain analysis could not read the elevation layer.");
        } finally {
            pool.shutdownNow();
        }
    }

    private static List<double[]> closedRing(List<double[]> ring) {
        if (ring == null || ring.size() < 3) {
            throw new BadRequestException("Draw an area with at least three points.");
        }
        List<double[]> polygon = new ArrayList<>();
        for (double[] point : ring) {
            if (point == null || point.length < 2) {
                throw new BadRequestException("Each area point needs a longitude and a latitude.");
            }
            requirePoint(point[1], point[0]);
            polygon.add(new double[] { point[0], point[1] });
        }
        double[] first = polygon.get(0);
        double[] last = polygon.get(polygon.size() - 1);
        if (first[0] != last[0] || first[1] != last[1]) {
            polygon.add(new double[] { first[0], first[1] });
        }
        return polygon;
    }

    private static boolean inside(List<double[]> ring, double lon, double lat) {
        boolean inside = false;
        for (int i = 0, j = ring.size() - 1; i < ring.size(); j = i++) {
            double xi = ring.get(i)[0];
            double yi = ring.get(i)[1];
            double xj = ring.get(j)[0];
            double yj = ring.get(j)[1];
            boolean crosses = ((yi > lat) != (yj > lat))
                    && (lon < (xj - xi) * (lat - yi) / (yj - yi + 0.0) + xi);
            if (crosses) {
                inside = !inside;
            }
        }
        return inside;
    }

    private static void requirePoint(double latitude, double longitude) {
        if (latitude < -90 || latitude > 90 || longitude < -180 || longitude > 180) {
            throw new BadRequestException("Latitude must be between -90 and 90 and longitude between -180 and 180.");
        }
    }

    private static double haversine(double lat1, double lon1, double lat2, double lon2) {
        double earth = 6371000;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * earth * Math.asin(Math.min(1, Math.sqrt(a)));
    }
}
