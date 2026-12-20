package com.gis.warplan.service;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Reads an uncompressed or Deflate GeoTIFF height grid returned by WCS.
 * Row 0 of the result is the north edge.
 */
public final class GeoTiffParser {

    private GeoTiffParser() {
    }

    public static HeightGrid parse(byte[] body, boolean positiveUp) {
        if (body == null || body.length < 8) {
            return null;
        }
        try {
            return read(body, positiveUp);
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private static HeightGrid read(byte[] body, boolean positiveUp) {
        ByteOrder order;
        if (body[0] == 'I' && body[1] == 'I') {
            order = ByteOrder.LITTLE_ENDIAN;
        } else if (body[0] == 'M' && body[1] == 'M') {
            order = ByteOrder.BIG_ENDIAN;
        } else {
            return null;
        }
        ByteBuffer buffer = ByteBuffer.wrap(body).order(order);
        if (Short.toUnsignedInt(buffer.getShort(2)) != 42) {
            return null;
        }
        int ifd = buffer.getInt(4);
        if (ifd < 0 || ifd + 2 > body.length) {
            return null;
        }
        int entries = Short.toUnsignedInt(buffer.getShort(ifd));
        Integer width = null;
        Integer height = null;
        Integer bits = null;
        int compression = 1;
        int samples = 1;
        int sampleFormat = 1;
        int[] stripOffsets = null;
        int[] stripCounts = null;
        Integer rowsPerStrip = null;
        Integer tileWidth = null;
        Integer tileHeight = null;
        int[] tileOffsets = null;
        int[] tileCounts = null;
        double[] pixelScale = null;
        double[] tiepoint = null;
        double[] transform = null;
        for (int i = 0; i < entries; i++) {
            int entry = ifd + 2 + i * 12;
            if (entry + 12 > body.length) {
                return null;
            }
            int tag = Short.toUnsignedInt(buffer.getShort(entry));
            int type = Short.toUnsignedInt(buffer.getShort(entry + 2));
            int count = buffer.getInt(entry + 4);
            int value = entry + 8;
            switch (tag) {
                case 256 -> width = firstInt(buffer, body, type, count, value);
                case 257 -> height = firstInt(buffer, body, type, count, value);
                case 258 -> bits = firstInt(buffer, body, type, count, value);
                case 259 -> compression = firstInt(buffer, body, type, count, value);
                case 273 -> stripOffsets = ints(buffer, body, type, count, value);
                case 277 -> samples = firstInt(buffer, body, type, count, value);
                case 278 -> rowsPerStrip = firstInt(buffer, body, type, count, value);
                case 279 -> stripCounts = ints(buffer, body, type, count, value);
                case 322 -> tileWidth = firstInt(buffer, body, type, count, value);
                case 323 -> tileHeight = firstInt(buffer, body, type, count, value);
                case 324 -> tileOffsets = ints(buffer, body, type, count, value);
                case 325 -> tileCounts = ints(buffer, body, type, count, value);
                case 339 -> sampleFormat = firstInt(buffer, body, type, count, value);
                case 33550 -> pixelScale = doubles(buffer, body, type, count, value);
                case 33922 -> tiepoint = doubles(buffer, body, type, count, value);
                case 34264 -> transform = doubles(buffer, body, type, count, value);
                default -> {
                }
            }
        }
        if (width == null || height == null || bits == null || width < 2 || height < 2 || samples != 1) {
            return null;
        }
        if (compression != 1 && compression != 8) {
            return null;
        }
        double[] raw = new double[width * height];
        Arrays.fill(raw, Double.NaN);
        if (tileOffsets != null && tileCounts != null && tileWidth != null && tileHeight != null) {
            if (!readTiles(body, order, raw, width, height, bits, sampleFormat, compression, tileWidth, tileHeight,
                    tileOffsets, tileCounts)) {
                return null;
            }
        } else if (stripOffsets != null && stripCounts != null) {
            int rows = rowsPerStrip == null || rowsPerStrip <= 0 ? height : rowsPerStrip;
            if (!readStrips(body, order, raw, width, height, bits, sampleFormat, compression, rows, stripOffsets,
                    stripCounts)) {
                return null;
            }
        } else {
            return null;
        }
        double[] bounds = bounds(width, height, pixelScale, tiepoint, transform);
        if (bounds == null) {
            return null;
        }
        double[] values = new double[raw.length];
        for (int i = 0; i < raw.length; i++) {
            if (!Double.isFinite(raw[i])) {
                values[i] = Double.NaN;
                continue;
            }
            Double heightM = MapElevationService.heightMeters(MapElevationService.classify(raw[i], positiveUp));
            values[i] = heightM == null ? Double.NaN : heightM;
        }
        if (bounds[4] > 0) {
            flipRows(values, width, height);
        }
        return new HeightGrid(bounds[0], bounds[1], bounds[2], bounds[3], width, height, values);
    }

    private static boolean readTiles(byte[] body, ByteOrder order, double[] raw, int width, int height, int bits,
            int sampleFormat, int compression, int tileWidth, int tileHeight, int[] offsets, int[] counts) {
        int across = (width + tileWidth - 1) / tileWidth;
        int down = (height + tileHeight - 1) / tileHeight;
        if (offsets.length < across * down || counts.length < across * down) {
            return false;
        }
        int bytesPerSample = bits / 8;
        for (int tile = 0; tile < across * down; tile++) {
            byte[] decoded = inflate(body, offsets[tile], counts[tile], compression);
            if (decoded == null || decoded.length < tileWidth * tileHeight * bytesPerSample) {
                return false;
            }
            int originX = (tile % across) * tileWidth;
            int originY = (tile / across) * tileHeight;
            for (int row = 0; row < tileHeight; row++) {
                int y = originY + row;
                if (y >= height) {
                    break;
                }
                for (int col = 0; col < tileWidth; col++) {
                    int x = originX + col;
                    if (x >= width) {
                        break;
                    }
                    int at = (row * tileWidth + col) * bytesPerSample;
                    raw[y * width + x] = sample(decoded, at, bits, sampleFormat, order);
                }
            }
        }
        return true;
    }

    private static boolean readStrips(byte[] body, ByteOrder order, double[] raw, int width, int height, int bits,
            int sampleFormat, int compression, int rowsPerStrip, int[] offsets, int[] counts) {
        int bytesPerSample = bits / 8;
        int row = 0;
        for (int strip = 0; strip < offsets.length && row < height; strip++) {
            int rows = Math.min(rowsPerStrip, height - row);
            byte[] decoded = inflate(body, offsets[strip], counts[strip], compression);
            if (decoded == null || decoded.length < rows * width * bytesPerSample) {
                return false;
            }
            for (int y = 0; y < rows; y++) {
                for (int x = 0; x < width; x++) {
                    int at = (y * width + x) * bytesPerSample;
                    raw[(row + y) * width + x] = sample(decoded, at, bits, sampleFormat, order);
                }
            }
            row += rows;
        }
        return row >= height;
    }

    private static byte[] inflate(byte[] body, int offset, int count, int compression) {
        if (offset < 0 || count < 0 || offset + count > body.length) {
            return null;
        }
        if (compression == 1) {
            return Arrays.copyOfRange(body, offset, offset + count);
        }
        Inflater inflater = new Inflater();
        inflater.setInput(body, offset, count);
        byte[] out = new byte[Math.max(count * 8, 1024)];
        int written = 0;
        try {
            while (!inflater.finished()) {
                if (written == out.length) {
                    out = Arrays.copyOf(out, out.length * 2);
                }
                int n = inflater.inflate(out, written, out.length - written);
                if (n == 0 && inflater.needsInput()) {
                    break;
                }
                written += n;
            }
        } catch (DataFormatException exception) {
            return null;
        } finally {
            inflater.end();
        }
        return Arrays.copyOf(out, written);
    }

    private static double sample(byte[] data, int at, int bits, int sampleFormat, ByteOrder order) {
        ByteBuffer buffer = ByteBuffer.wrap(data).order(order);
        if (sampleFormat == 3 && bits == 32) {
            return buffer.getFloat(at);
        }
        if (sampleFormat == 3 && bits == 64) {
            return buffer.getDouble(at);
        }
        if (bits == 16 && sampleFormat == 2) {
            return buffer.getShort(at);
        }
        if (bits == 16) {
            return Short.toUnsignedInt(buffer.getShort(at));
        }
        if (bits == 32 && sampleFormat == 2) {
            return buffer.getInt(at);
        }
        if (bits == 32) {
            return Integer.toUnsignedLong(buffer.getInt(at));
        }
        if (bits == 8) {
            return Byte.toUnsignedInt(data[at]);
        }
        return Double.NaN;
    }

    private static double[] bounds(int width, int height, double[] pixelScale, double[] tiepoint, double[] transform) {
        if (transform != null && transform.length >= 8) {
            double originX = transform[3];
            double originY = transform[7];
            double scaleX = transform[0];
            double scaleY = transform[5];
            if (scaleX == 0 || scaleY == 0) {
                return null;
            }
            double west = Math.min(originX, originX + scaleX * width);
            double east = Math.max(originX, originX + scaleX * width);
            double north = Math.max(originY, originY + scaleY * height);
            double south = Math.min(originY, originY + scaleY * height);
            return new double[] { west, south, east, north, scaleY };
        }
        if (pixelScale == null || pixelScale.length < 2 || tiepoint == null || tiepoint.length < 6) {
            return null;
        }
        double scaleX = pixelScale[0];
        double scaleY = pixelScale[1];
        if (scaleX == 0 || scaleY == 0) {
            return null;
        }
        double west = tiepoint[3] - tiepoint[0] * scaleX;
        double north = tiepoint[4] + tiepoint[1] * scaleY;
        return new double[] { west, north - scaleY * height, west + scaleX * width, north, -scaleY };
    }

    private static void flipRows(double[] values, int width, int height) {
        for (int row = 0; row < height / 2; row++) {
            int other = height - 1 - row;
            for (int col = 0; col < width; col++) {
                int a = row * width + col;
                int b = other * width + col;
                double swap = values[a];
                values[a] = values[b];
                values[b] = swap;
            }
        }
    }

    private static Integer firstInt(ByteBuffer buffer, byte[] body, int type, int count, int valueOffset) {
        int[] values = ints(buffer, body, type, count, valueOffset);
        return values == null || values.length == 0 ? null : values[0];
    }

    private static int[] ints(ByteBuffer buffer, byte[] body, int type, int count, int valueOffset) {
        int size = type == 3 ? 2 : 4;
        if (count <= 0 || (type != 3 && type != 4)) {
            return null;
        }
        int start = count * size <= 4 ? valueOffset : buffer.getInt(valueOffset);
        if (start < 0 || start + count * size > body.length) {
            return null;
        }
        int[] values = new int[count];
        for (int i = 0; i < count; i++) {
            values[i] = type == 3 ? Short.toUnsignedInt(buffer.getShort(start + i * 2)) : buffer.getInt(start + i * 4);
        }
        return values;
    }

    private static double[] doubles(ByteBuffer buffer, byte[] body, int type, int count, int valueOffset) {
        if (type != 12 || count <= 0) {
            return null;
        }
        int start = buffer.getInt(valueOffset);
        if (start < 0 || start + count * 8 > body.length) {
            return null;
        }
        double[] values = new double[count];
        for (int i = 0; i < count; i++) {
            values[i] = buffer.getDouble(start + i * 8);
        }
        return values;
    }
}
