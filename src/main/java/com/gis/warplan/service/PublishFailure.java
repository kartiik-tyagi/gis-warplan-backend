package com.gis.warplan.service;

import java.util.Locale;

/**
 * Turns a GeoServer or upload failure into a short reason and what to do next.
 */
public final class PublishFailure {

    private PublishFailure() {
    }

    public static String explain(String raw) {
        String detail = clean(raw);
        String lower = detail.toLowerCase(Locale.ROOT);
        if (lower.contains("unauthorized") || lower.contains(" 401") || lower.contains("(401)")
                || lower.contains(" 403") || lower.contains("(403)")) {
            return "GeoServer rejected the login. Open Map Servers, correct the REST username and password, run Test REST, then Retry failed.";
        }
        if (lower.contains("could not reach") || lower.contains("connection refused") || lower.contains("timed out")
                || lower.contains("connection reset")) {
            return "Warplan could not reach GeoServer. Confirm GeoServer is running and the REST URL on Map Servers is correct from the API machine. " + clip(detail);
        }
        if (lower.contains("from crs bounds") || lower.contains("default crs is not")) {
            return detail;
        }
        if (lower.contains("bounding box") || lower.contains("envelope") || lower.contains("unable to compute")
                || lower.contains("failed to compute")) {
            return "GeoServer could not read a bounding box from this file. Set Bounding boxes to Skip when this layer does not need new bounds, or to From CRS bounds when you know the CRS and set Default CRS to EPSG:4326 or EPSG:3857. " + clip(detail);
        }
        if (lower.contains("no crs") || lower.contains("missing crs") || lower.contains(".prj")
                || lower.contains("could not find a crs") || lower.contains("unprojected")) {
            return "This file has no projection. Add a .prj (shapefile) or a georeferenced GeoTIFF, or set Default CRS and Bounding boxes to From CRS bounds. " + clip(detail);
        }
        if (lower.contains("unable to acquire a reader") || lower.contains("error occured unzipping")
                || lower.contains("error occurred unzipping") || lower.contains("not a valid shapefile")
                || lower.contains(".shp") || lower.contains("no such file")) {
            return "GeoServer could not read the file. A shapefile zip needs .shp, .shx, and .dbf together (and .prj when you have one). A GeoTIFF must be a real .tif. " + clip(detail);
        }
        if (lower.contains("dted") || lower.contains(".dt0") || lower.contains(".dt1") || lower.contains(".dt2")) {
            return "GeoServer refused the DTED file. Install the DTED coverage format on GeoServer, or convert the cell to GeoTIFF and publish that. " + clip(detail);
        }
        if (lower.contains("already exists")) {
            return "A layer with this name already exists on GeoServer. Set Overwrite policy to Rename or Overwrite, then publish again. " + clip(detail);
        }
        if (lower.contains("exceeds the maximum") || lower.contains("maximum size") || lower.contains("too large")) {
            return "The file is larger than the upload limit. Split or compress it, or raise the limit, then publish again.";
        }
        if (lower.contains("no resource") || lower.contains(" 404") || lower.contains("(404)")) {
            return "The file was sent, but GeoServer did not publish a layer under the name you chose. Rename the shapefile inside the zip so it matches the layer name, or set Bounding boxes to Skip and check the GeoServer layer list. " + clip(detail);
        }
        if (detail.isBlank()) {
            return "Publish failed. GeoServer did not return a reason. Check that GeoServer is running, then Retry failed.";
        }
        return "Publish failed. " + clip(detail);
    }

    private static String clean(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
        return text;
    }

    private static String clip(String detail) {
        if (detail == null || detail.isBlank()) {
            return "";
        }
        String text = detail.length() > 500 ? detail.substring(0, 500) + "…" : detail;
        return "GeoServer said: " + text;
    }
}
