package com.gis.warplan.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Parses an ArcGrid / AAIG ASCII coverage into a height grid. */
public final class ArcGridParser {

    private ArcGridParser() {
    }

    public static HeightGrid parse(String body, boolean positiveUp) {
        if (body == null || body.isBlank() || body.trim().startsWith("<")) {
            return null;
        }
        String[] lines = body.replace("\r", "").split("\n");
        Integer cols = null;
        Integer rows = null;
        Double xll = null;
        Double yll = null;
        Double cell = null;
        Double nodata = null;
        boolean center = false;
        int index = 0;
        while (index < lines.length) {
            String line = lines[index].trim();
            index++;
            if (line.isEmpty()) {
                continue;
            }
            String[] parts = line.split("\\s+");
            if (parts.length < 2) {
                index--;
                break;
            }
            String key = parts[0].toLowerCase(Locale.ROOT);
            if ("ncols".equals(key)) {
                cols = Integer.valueOf(parts[1]);
            } else if ("nrows".equals(key)) {
                rows = Integer.valueOf(parts[1]);
            } else if ("xllcorner".equals(key)) {
                xll = Double.valueOf(parts[1]);
                center = false;
            } else if ("xllcenter".equals(key)) {
                xll = Double.valueOf(parts[1]);
                center = true;
            } else if ("yllcorner".equals(key)) {
                yll = Double.valueOf(parts[1]);
            } else if ("yllcenter".equals(key)) {
                yll = Double.valueOf(parts[1]);
                center = true;
            } else if ("cellsize".equals(key)) {
                cell = Double.valueOf(parts[1]);
            } else if ("nodata_value".equals(key)) {
                nodata = Double.valueOf(parts[1]);
            } else {
                index--;
                break;
            }
        }
        if (cols == null || rows == null || xll == null || yll == null || cell == null || cols < 2 || rows < 2) {
            return null;
        }
        List<Double> numbers = new ArrayList<>(cols * rows);
        while (index < lines.length && numbers.size() < cols * rows) {
            String line = lines[index++].trim();
            if (line.isEmpty()) {
                continue;
            }
            for (String token : line.split("\\s+")) {
                numbers.add(Double.valueOf(token));
            }
        }
        if (numbers.size() < cols * rows) {
            return null;
        }
        double[] values = new double[cols * rows];
        for (int i = 0; i < values.length; i++) {
            double raw = numbers.get(i);
            if (nodata != null && Double.compare(raw, nodata) == 0) {
                values[i] = Double.NaN;
            } else {
                Double height = MapElevationService.heightMeters(MapElevationService.classify(raw, positiveUp));
                values[i] = height == null ? Double.NaN : height;
            }
        }
        double west = center ? xll - cell / 2d : xll;
        double south = center ? yll - cell / 2d : yll;
        double east = west + cols * cell;
        double north = south + rows * cell;
        return new HeightGrid(west, south, east, north, cols, rows, values);
    }
}
