package com.gis.warplan.config;

import java.sql.Connection;
import java.sql.Statement;

import javax.sql.DataSource;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Hibernate {@code ddl-auto: update} sometimes skips new boolean columns on existing
 * PostgreSQL tables. Force-add critical columns before the first request.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SchemaColumnEnsureRunner implements ApplicationRunner {

    private static final Logger log = LogManager.getLogger(SchemaColumnEnsureRunner.class);

    private final DataSource dataSource;

    public SchemaColumnEnsureRunner(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            statement.executeUpdate(
                    "ALTER TABLE map_layer_group ADD COLUMN IF NOT EXISTS transparent boolean not null default true");
            statement.executeUpdate(
                    "ALTER TABLE map_layer_group ADD COLUMN IF NOT EXISTS base_layer boolean not null default false");
            statement.executeUpdate(
                    "ALTER TABLE map_layer ADD COLUMN IF NOT EXISTS footprint_enabled boolean not null default false");
            statement.executeUpdate("ALTER TABLE map_layer ADD COLUMN IF NOT EXISTS footprint_min_zoom integer");
            statement.executeUpdate("ALTER TABLE map_layer ADD COLUMN IF NOT EXISTS footprint_max_zoom integer");
            statement.executeUpdate("ALTER TABLE map_layer ADD COLUMN IF NOT EXISTS footprint_icon varchar(255)");
            statement.executeUpdate("ALTER TABLE map_layer ADD COLUMN IF NOT EXISTS west double precision");
            statement.executeUpdate("ALTER TABLE map_layer ADD COLUMN IF NOT EXISTS south double precision");
            statement.executeUpdate("ALTER TABLE map_layer ADD COLUMN IF NOT EXISTS east double precision");
            statement.executeUpdate("ALTER TABLE map_layer ADD COLUMN IF NOT EXISTS north double precision");
            statement.executeUpdate(
                    "ALTER TABLE publish_job ADD COLUMN IF NOT EXISTS sync_groups boolean not null default false");
            statement.executeUpdate(
                    "ALTER TABLE publish_job ADD COLUMN IF NOT EXISTS bbox_policy varchar(16) not null default 'SKIP'");
            statement.executeUpdate("ALTER TABLE publish_job ADD COLUMN IF NOT EXISTS native_minx double precision");
            statement.executeUpdate("ALTER TABLE publish_job ADD COLUMN IF NOT EXISTS native_miny double precision");
            statement.executeUpdate("ALTER TABLE publish_job ADD COLUMN IF NOT EXISTS native_maxx double precision");
            statement.executeUpdate("ALTER TABLE publish_job ADD COLUMN IF NOT EXISTS native_maxy double precision");
            statement.executeUpdate("ALTER TABLE publish_job ADD COLUMN IF NOT EXISTS lat_minx double precision");
            statement.executeUpdate("ALTER TABLE publish_job ADD COLUMN IF NOT EXISTS lat_miny double precision");
            statement.executeUpdate("ALTER TABLE publish_job ADD COLUMN IF NOT EXISTS lat_maxx double precision");
            statement.executeUpdate("ALTER TABLE publish_job ADD COLUMN IF NOT EXISTS lat_maxy double precision");
            statement.executeUpdate(
                    "ALTER TABLE publish_job_item ADD COLUMN IF NOT EXISTS result_note varchar(500)");
            statement.executeUpdate("ALTER TABLE side ADD COLUMN IF NOT EXISTS asset_folder varchar(120)");
            log.info("Ensured publish bounding-box columns exist");
        }
    }
}
