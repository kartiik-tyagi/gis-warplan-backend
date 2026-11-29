package com.gis.warplan.config;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import com.gis.warplan.service.GeoServerImportService;

/**
 * Layer groups can remain after their member rows were bulk-deleted, so the map still
 * shows the GeoServer group WMS while Map Layers is empty. Re-hydrate those members.
 */
@Component
@Order(25)
public class MapLayerGroupMemberRepairRunner implements ApplicationRunner {

    private static final Logger log = LogManager.getLogger(MapLayerGroupMemberRepairRunner.class);

    private final GeoServerImportService imports;

    public MapLayerGroupMemberRepairRunner(GeoServerImportService imports) {
        this.imports = imports;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            int repaired = imports.repairEmptyGroupMembers();
            if (repaired > 0) {
                log.info("Repaired {} layer group(s) with missing catalog members", repaired);
            }
        } catch (Exception error) {
            log.warn("Could not repair empty layer-group members: {}", error.getMessage());
        }
    }
}
