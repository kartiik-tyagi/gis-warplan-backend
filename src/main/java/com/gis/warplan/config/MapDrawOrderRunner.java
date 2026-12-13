package com.gis.warplan.config;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import com.gis.warplan.service.MapCatalogService;

/** Give tied map layers and groups distinct draw orders so the map stacks them the same way every time. */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public class MapDrawOrderRunner implements ApplicationRunner {

    private static final Logger log = LogManager.getLogger(MapDrawOrderRunner.class);

    private final MapCatalogService catalog;

    public MapDrawOrderRunner(MapCatalogService catalog) {
        this.catalog = catalog;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            int changed = catalog.normalizeDrawOrder();
            if (changed > 0) {
                log.info("Renumbered draw order on {} map layer row(s)", changed);
            }
        } catch (RuntimeException error) {
            log.warn("Could not renumber map draw order: {}", error.getMessage());
        }
    }
}
