package com.gis.warplan.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.gis.warplan.domain.GisServer;
import com.gis.warplan.domain.MapLayer;
import com.gis.warplan.service.geoserver.GeoServerCapabilityCache;
import com.gis.warplan.service.geoserver.GeoServerServiceAddresses;

class GeoServerFlexibilityTest {

    @Test
    void workspaceUrlFallsBackToGlobalServiceForAnotherWorkspace() {
        GisServer server = new GisServer();
        server.setWmsUrl("http://127.0.0.1:8080/geoserver/ne/wms");
        server.setWfsUrl("http://127.0.0.1:8080/geoserver/ne/wfs");
        GeoServerServiceAddresses.Resolved sf = GeoServerServiceAddresses.resolve(server, "sf:roads");
        assertThat(sf.wmsUrl()).isEqualTo("http://127.0.0.1:8080/geoserver/wms");
        assertThat(sf.wfsUrl()).isEqualTo("http://127.0.0.1:8080/geoserver/wfs");
        assertThat(sf.wmtsUrl()).isEqualTo("http://127.0.0.1:8080/geoserver/gwc/service/wmts");
        assertThat(sf.wcsUrl()).isEqualTo("http://127.0.0.1:8080/geoserver/wcs");

        GeoServerServiceAddresses.Resolved ne = GeoServerServiceAddresses.resolve(server, "ne:countries");
        assertThat(ne.wmsUrl()).isEqualTo("http://127.0.0.1:8080/geoserver/ne/wms");
    }

    @Test
    void emptySideSelectionAllowsEverySide() {
        assertThat(MapCatalogService.allowedForSide(null, 1L)).isTrue();
        assertThat(MapCatalogService.allowedForSide("", 2L)).isTrue();
        assertThat(MapCatalogService.allowedForSide("1,2", 2L)).isTrue();
        assertThat(MapCatalogService.allowedForSide("1", 2L)).isFalse();
    }

    @Test
    void demChoiceUsesExtentAndFinerResolution() {
        MapLayer coarse = dem("sfdem-coarse", -10, -10, 10, 10, 90d, 10);
        MapLayer fine = dem("sfdem-fine", -2, -2, 2, 2, 30d, 20);
        assertThat(MapElevationService.covers(fine, 0, 0)).isTrue();
        assertThat(MapElevationService.covers(fine, 5, 5)).isFalse();
        assertThat(MapElevationService.isElevationCandidate(coarse)).isTrue();
        MapLayer precip = dem("nurc:Arc_Sample", -2, -2, 2, 2, 30d, 30);
        precip.setElevationRaster(false);
        precip.setLabel("Precipitation");
        precip.setGsTitle("precip30min");
        assertThat(MapElevationService.isElevationCandidate(precip)).isFalse();
    }

    @Test
    void projectedCoverageWindowUsesNativeAxes() {
        double[] spearfish = CoverageCrs.toNative("EPSG:26713", -103.73, 44.43);
        assertThat(spearfish).isNotNull();
        assertThat(spearfish[0]).isBetween(580_000d, 620_000d);
        assertThat(spearfish[1]).isBetween(4_900_000d, 4_940_000d);
        double[] window = CoverageCrs.nativeWindow("EPSG:26713", -103.80, 44.40, -103.70, 44.50);
        assertThat(window).isNotNull();
        assertThat(window[0]).isLessThan(window[2]);
        assertThat(window[1]).isLessThan(window[3]);
        String url = DemLayerService.nativeCoverageUrl("http://127.0.0.1:8080/geoserver/wcs", "?", "sf:sfdem",
                "EPSG:26713", -103.80, 44.40, -103.70, 44.50);
        assertThat(url).contains("SUBSETTINGCRS=").contains("EPSG").contains("26713");
        assertThat(url).contains("E%28").contains("N%28");
    }

    @Test
    void capabilityNamesMatchQualifiedOrShortLayer() {
        GeoServerCapabilityCache cache = new GeoServerCapabilityCache();
        assertThat(cache.advertises(java.util.Set.of("sf:roads"), "sf:roads")).isTrue();
        assertThat(cache.advertises(java.util.Set.of("roads"), "sf:roads")).isTrue();
        assertThat(cache.advertises(java.util.Set.of("ne:roads"), "sf:roads")).isFalse();
    }

    private static MapLayer dem(String name, double west, double south, double east, double north, double resolution,
            int sortOrder) {
        MapLayer layer = new MapLayer();
        layer.setWmsLayers(name.contains(":") ? name : "sf:" + name);
        layer.setLabel(name);
        layer.setLayerKind("coverage");
        layer.setWest(west);
        layer.setSouth(south);
        layer.setEast(east);
        layer.setNorth(north);
        layer.setRasterResolutionM(resolution);
        layer.setSortOrder(sortOrder);
        layer.setActive(true);
        return layer;
    }
}
