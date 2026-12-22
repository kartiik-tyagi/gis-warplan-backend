package com.gis.warplan.service;

import java.util.Locale;

/**
 * Converts a longitude/latitude window into the coverage CRS so WCS can subset
 * projected rasters on their own axes.
 */
public final class CoverageCrs {

    private CoverageCrs() {
    }

    public static String epsg(String nativeCrs) {
        if (nativeCrs == null || nativeCrs.isBlank()) {
            return "";
        }
        String text = nativeCrs.trim().toUpperCase(Locale.ROOT);
        int slash = Math.max(text.lastIndexOf('/'), text.lastIndexOf(':'));
        String code = slash >= 0 ? text.substring(slash + 1) : text;
        return code.replaceAll("[^0-9]", "");
    }

    public static boolean geographic(String nativeCrs) {
        String code = epsg(nativeCrs);
        return code.isBlank() || "4326".equals(code) || "4269".equals(code) || "4267".equals(code);
    }

    /** Native easting/northing, or longitude/latitude for a geographic coverage. */
    public static double[] toNative(String nativeCrs, double longitude, double latitude) {
        String code = epsg(nativeCrs);
        if (geographic(nativeCrs)) {
            return new double[] { longitude, latitude };
        }
        if ("3857".equals(code) || "900913".equals(code)) {
            return mercator(longitude, latitude);
        }
        int numeric = parse(code);
        if (numeric >= 32601 && numeric <= 32660) {
            return utm(longitude, latitude, numeric - 32600, true, true);
        }
        if (numeric >= 32701 && numeric <= 32760) {
            return utm(longitude, latitude, numeric - 32700, false, true);
        }
        if (numeric >= 26703 && numeric <= 26722) {
            return utm(longitude, latitude, numeric - 26700, true, false);
        }
        return null;
    }

    public static double[] nativeWindow(String nativeCrs, double west, double south, double east, double north) {
        double[][] corners = {
                toNative(nativeCrs, west, south),
                toNative(nativeCrs, west, north),
                toNative(nativeCrs, east, south),
                toNative(nativeCrs, east, north),
        };
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        for (double[] corner : corners) {
            if (corner == null) {
                return null;
            }
            minX = Math.min(minX, corner[0]);
            minY = Math.min(minY, corner[1]);
            maxX = Math.max(maxX, corner[0]);
            maxY = Math.max(maxY, corner[1]);
        }
        if (!(minX < maxX) || !(minY < maxY)) {
            return null;
        }
        return new double[] { minX, minY, maxX, maxY };
    }

    private static int parse(String code) {
        try {
            return Integer.parseInt(code);
        } catch (NumberFormatException exception) {
            return -1;
        }
    }

    private static double[] mercator(double longitude, double latitude) {
        double x = longitude * 20037508.342789244d / 180d;
        double clipped = Math.max(-85.05112878d, Math.min(85.05112878d, latitude));
        double y = Math.log(Math.tan(Math.PI / 4d + Math.toRadians(clipped) / 2d)) * 6378137d;
        return new double[] { x, y };
    }

    private static double[] utm(double longitude, double latitude, int zone, boolean north, boolean wgs84) {
        double a = wgs84 ? 6378137d : 6378206.4d;
        double f = wgs84 ? 1d / 298.257223563d : 1d / 294.978698214d;
        double k0 = 0.9996d;
        double e2 = f * (2d - f);
        double ep2 = e2 / (1d - e2);
        double lat = Math.toRadians(latitude);
        double lon = Math.toRadians(longitude);
        double lon0 = Math.toRadians(zone * 6d - 183d);
        double n = a / Math.sqrt(1d - e2 * Math.sin(lat) * Math.sin(lat));
        double t = Math.tan(lat) * Math.tan(lat);
        double c = ep2 * Math.cos(lat) * Math.cos(lat);
        double aa = Math.cos(lat) * (lon - lon0);
        double m = a * ((1d - e2 / 4d - 3d * e2 * e2 / 64d - 5d * e2 * e2 * e2 / 256d) * lat
                - (3d * e2 / 8d + 3d * e2 * e2 / 32d + 45d * e2 * e2 * e2 / 1024d) * Math.sin(2d * lat)
                + (15d * e2 * e2 / 256d + 45d * e2 * e2 * e2 / 1024d) * Math.sin(4d * lat)
                - (35d * e2 * e2 * e2 / 3072d) * Math.sin(6d * lat));
        double easting = k0 * n * (aa + (1d - t + c) * aa * aa * aa / 6d
                + (5d - 18d * t + t * t + 72d * c - 58d * ep2) * Math.pow(aa, 5) / 120d) + 500000d;
        double northing = k0 * (m + n * Math.tan(lat) * (aa * aa / 2d
                + (5d - t + 9d * c + 4d * c * c) * Math.pow(aa, 4) / 24d
                + (61d - 58d * t + t * t + 600d * c - 330d * ep2) * Math.pow(aa, 6) / 720d));
        if (!north) {
            northing += 10000000d;
        }
        return new double[] { easting, northing };
    }
}
