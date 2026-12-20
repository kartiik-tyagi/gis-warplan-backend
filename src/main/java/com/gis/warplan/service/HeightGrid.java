package com.gis.warplan.service;

/**
 * Regular lat/lon height field. Row 0 is the north edge. Heights are metres AMSL.
 */
public final class HeightGrid {

    private final double west;
    private final double south;
    private final double east;
    private final double north;
    private final int cols;
    private final int rows;
    private final double[] values;

    public HeightGrid(double west, double south, double east, double north, int cols, int rows, double[] values) {
        this.west = west;
        this.south = south;
        this.east = east;
        this.north = north;
        this.cols = cols;
        this.rows = rows;
        this.values = values;
    }

    public Double sample(double latitude, double longitude) {
        if (cols < 2 || rows < 2 || longitude < west || longitude > east || latitude < south || latitude > north) {
            return null;
        }
        double x = (longitude - west) / (east - west) * (cols - 1);
        double y = (north - latitude) / (north - south) * (rows - 1);
        int x0 = (int) Math.floor(x);
        int y0 = (int) Math.floor(y);
        int x1 = Math.min(cols - 1, x0 + 1);
        int y1 = Math.min(rows - 1, y0 + 1);
        Double v00 = cell(x0, y0);
        Double v10 = cell(x1, y0);
        Double v01 = cell(x0, y1);
        Double v11 = cell(x1, y1);
        if (v00 == null || v10 == null || v01 == null || v11 == null) {
            return firstPresent(v00, v10, v01, v11);
        }
        double tx = x - x0;
        double ty = y - y0;
        double northMix = v00 + (v10 - v00) * tx;
        double southMix = v01 + (v11 - v01) * tx;
        return northMix + (southMix - northMix) * ty;
    }

    private Double cell(int col, int row) {
        double value = values[row * cols + col];
        return Double.isFinite(value) ? value : null;
    }

    private static Double firstPresent(Double... values) {
        for (Double value : values) {
            if (value != null) {
                return value;
            }
        }
        return null;
    }
}
