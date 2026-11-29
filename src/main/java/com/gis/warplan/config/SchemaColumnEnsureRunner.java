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
            log.info("Ensured map_layer_group.transparent and map_layer_group.base_layer exist");
        }
    }
}
