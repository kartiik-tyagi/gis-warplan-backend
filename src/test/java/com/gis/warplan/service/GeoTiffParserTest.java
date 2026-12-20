package com.gis.warplan.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

class GeoTiffParserTest {

    @Test
    void readsNorthUpFloatGrid() {
        byte[] tiff = sample();
        HeightGrid grid = GeoTiffParser.parse(tiff, true);
        assertThat(grid).isNotNull();
        assertThat(grid.sample(28.2, 77.0)).isEqualTo(10d);
        assertThat(grid.sample(28.0, 77.2)).isEqualTo(40d);
    }

    @Test
    void readsLiveGeoServerSampleWhenPresent() throws Exception {
        Path sample = Path.of("D:/work/local-geoserver/downloads/wcs201.tif");
        if (!Files.isRegularFile(sample)) {
            return;
        }
        HeightGrid grid = GeoTiffParser.parse(Files.readAllBytes(sample), true);
        assertThat(grid).isNotNull();
        Double delhi = grid.sample(28.61, 77.21);
        assertThat(delhi).isNotNull();
        assertThat(delhi).isBetween(150d, 280d);
    }

    private static byte[] sample() {
        // 2x2 float32 strip GeoTIFF, north-up, 0.1 degree cells from 77E 28.2N.
        ByteBuffer buffer = ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN);
        buffer.put((byte) 'I').put((byte) 'I').putShort((short) 42).putInt(8);
        int entries = 11;
        buffer.putShort((short) entries);
        int dataAt = 8 + 2 + entries * 12 + 4;
        putShort(buffer, 256, 2);
        putShort(buffer, 257, 2);
        putShort(buffer, 258, 32);
        putShort(buffer, 259, 1);
        putShort(buffer, 277, 1);
        putInt(buffer, 273, dataAt);
        putInt(buffer, 279, 16);
        putShort(buffer, 339, 3);
        int scaleAt = dataAt + 16;
        int tieAt = scaleAt + 24;
        putOffset(buffer, 33550, 12, 3, scaleAt);
        putOffset(buffer, 33922, 12, 6, tieAt);
        putShort(buffer, 278, 2);
        buffer.putInt(0);
        buffer.position(dataAt);
        buffer.putFloat(10).putFloat(20).putFloat(30).putFloat(40);
        buffer.position(scaleAt);
        buffer.putDouble(0.1).putDouble(0.1).putDouble(0);
        buffer.position(tieAt);
        buffer.putDouble(0).putDouble(0).putDouble(0).putDouble(77).putDouble(28.2).putDouble(0);
        return buffer.array();
    }

    private static void putShort(ByteBuffer buffer, int tag, int value) {
        buffer.putShort((short) tag).putShort((short) 3).putInt(1).putShort((short) value).putShort((short) 0);
    }

    private static void putInt(ByteBuffer buffer, int tag, int value) {
        buffer.putShort((short) tag).putShort((short) 4).putInt(1).putInt(value);
    }

    private static void putOffset(ByteBuffer buffer, int tag, int type, int count, int offset) {
        buffer.putShort((short) tag).putShort((short) type).putInt(count).putInt(offset);
    }
}
