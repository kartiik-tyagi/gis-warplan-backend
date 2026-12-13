package com.gis.warplan.config;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.sql.DataSource;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import com.gis.warplan.domain.enums.EnumCatalog;
import com.gis.warplan.domain.enums.EnumCatalog.AttrDef;
import com.gis.warplan.domain.enums.EnumCatalog.ListDef;

import jakarta.persistence.Table;

/**
 * The enum catalog moved from {@code code} primary keys to numeric {@code id} keys.
 * Hibernate {@code ddl-auto: update} cannot change that. When an {@code enum_*} table still
 * has a {@code code} column, drop every enum table and recreate them in the id-based shape
 * so creates and choices stop failing with a generic server error.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class EnumCatalogSchemaRepairRunner implements ApplicationRunner {

    private static final Logger log = LogManager.getLogger(EnumCatalogSchemaRepairRunner.class);

    private final DataSource dataSource;

    public EnumCatalogSchemaRepairRunner(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            List<String> enumTables = enumTables(connection);
            if (enumTables.isEmpty()) {
                return;
            }
            boolean legacy = false;
            for (String table : enumTables) {
                if (hasColumn(connection, table, "code")) {
                    legacy = true;
                    break;
                }
            }
            dropRoleLrvTypeCodes(statement);
            if (!legacy) {
                return;
            }
            log.warn("Legacy enum_* tables still use a code key. Recreating {} enum table(s) for id-based enums.",
                    enumTables.size());
            for (String table : enumTables) {
                statement.executeUpdate("DROP TABLE IF EXISTS " + quote(table) + " CASCADE");
            }
            for (ListDef list : EnumCatalog.lists()) {
                String table = tableName(list);
                if (table == null) {
                    continue;
                }
                statement.executeUpdate(createSql(list, table));
            }
            log.info("Recreated enum catalog tables for id-based rows");
        } catch (Exception ex) {
            log.error("Enum catalog schema repair failed: {}", ex.getMessage(), ex);
            throw ex;
        }
    }

    private static void dropRoleLrvTypeCodes(Statement statement) {
        try {
            statement.executeUpdate("ALTER TABLE role DROP COLUMN IF EXISTS lrv_type_codes");
        } catch (Exception ex) {
            log.debug("role.lrv_type_codes drop skipped: {}", ex.getMessage());
        }
    }

    private static List<String> enumTables(Connection connection) throws Exception {
        DatabaseMetaData meta = connection.getMetaData();
        Set<String> names = new LinkedHashSet<>();
        try (ResultSet tables = meta.getTables(connection.getCatalog(), null, "%", new String[] {"TABLE"})) {
            while (tables.next()) {
                String name = tables.getString("TABLE_NAME");
                if (name != null && name.toLowerCase(Locale.ROOT).startsWith("enum_")) {
                    names.add(name);
                }
            }
        }
        return new ArrayList<>(names);
    }

    private static boolean hasColumn(Connection connection, String table, String column) throws Exception {
        DatabaseMetaData meta = connection.getMetaData();
        try (ResultSet columns = meta.getColumns(connection.getCatalog(), null, table, "%")) {
            while (columns.next()) {
                String name = columns.getString("COLUMN_NAME");
                if (column.equalsIgnoreCase(name)) {
                    return true;
                }
            }
        }
        // Some drivers only match the exact stored case.
        try (ResultSet columns = meta.getColumns(connection.getCatalog(), null, table.toLowerCase(Locale.ROOT), "%")) {
            while (columns.next()) {
                String name = columns.getString("COLUMN_NAME");
                if (column.equalsIgnoreCase(name)) {
                    return true;
                }
            }
        }
        try (ResultSet columns = meta.getColumns(connection.getCatalog(), null, table.toUpperCase(Locale.ROOT), "%")) {
            while (columns.next()) {
                String name = columns.getString("COLUMN_NAME");
                if (column.equalsIgnoreCase(name)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String tableName(ListDef list) {
        Table table = list.type().getAnnotation(Table.class);
        if (table == null || table.name() == null || table.name().isBlank()) {
            return null;
        }
        return table.name();
    }

    private static String createSql(ListDef list, String table) {
        StringBuilder sql = new StringBuilder();
        sql.append("CREATE TABLE ").append(quote(table)).append(" (");
        sql.append("id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY, ");
        if (list.sideSpecific()) {
            sql.append("side_id BIGINT NOT NULL, ");
        }
        sql.append("label VARCHAR(120) NOT NULL, ");
        sql.append("active BOOLEAN NOT NULL");
        for (AttrDef attr : list.attrs()) {
            if ("roleIds".equals(attr.type())) {
                sql.append(", allowed_role_ids JSON");
            } else if ("number".equals(attr.type()) && "latitude".equals(attr.key())) {
                sql.append(", latitude DOUBLE PRECISION NOT NULL");
            } else if ("number".equals(attr.type()) && "longitude".equals(attr.key())) {
                sql.append(", longitude DOUBLE PRECISION NOT NULL");
            }
        }
        sql.append(')');
        return sql.toString();
    }

    private static String quote(String identity) {
        return '"' + identity.replace("\"", "") + '"';
    }
}
