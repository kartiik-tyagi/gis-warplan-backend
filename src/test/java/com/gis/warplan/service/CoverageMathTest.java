package com.gis.warplan.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class CoverageMathTest {

    @Test
    void circleClosesAndRidgeShortensTheBlockedBearing() {
        List<CoverageMath.LonLat> circle = CoverageMath.circle(28.6, 77.2, 5000);
        assertThat(circle).hasSize(73);
        assertThat(circle.get(0).lat()).isEqualTo(circle.get(circle.size() - 1).lat());

        double[] flat = filled(9, 9, 100);
        HeightGrid open = grid(flat);
        double openNorth = CoverageMath.visibleRange(28.6, 77.2, 0, 4000, 110, 1000, open, 200);
        assertThat(openNorth).isGreaterThan(3000);

        double[] ridge = filled(9, 9, 100);
        for (int col = 0; col < 9; col++) {
            ridge[3 * 9 + col] = 2500;
        }
        HeightGrid blocked = grid(ridge);
        double blockedNorth = CoverageMath.visibleRange(28.6, 77.2, 0, 4000, 110, 400, blocked, 200);
        assertThat(blockedNorth).isLessThan(openNorth);
    }

    @Test
    void arcGridParserReadsHeights() {
        String body = """
                ncols 2
                nrows 2
                xllcorner 77.0
                yllcorner 28.0
                cellsize 0.1
                NODATA_value -9999
                10 20
                30 -9999
                """;
        HeightGrid grid = ArcGridParser.parse(body, true);
        assertThat(grid).isNotNull();
        assertThat(grid.sample(28.15, 77.05)).isEqualTo(10d);
    }

    private static double[] filled(int cols, int rows, double value) {
        double[] values = new double[cols * rows];
        java.util.Arrays.fill(values, value);
        return values;
    }

    private static HeightGrid grid(double[] values) {
        return new HeightGrid(77.1, 28.5, 77.3, 28.7, 9, 9, values);
    }
}
