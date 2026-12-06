package com.unify.querystudio.server;

import com.unify.querystudio.catalog.CatalogTable;
import com.unify.querystudio.compiler.SavedQuerySchema;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import org.apache.calcite.schema.SchemaPlus;
import org.apache.calcite.schema.lookup.LikePattern;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The table list the designer loads when a connection is picked: each table and view by name,
 * qualified name and kind, read lazily (requirement F2), so the list costs one metadata query
 * however large the catalog. A table's fields, key and foreign keys are read when it is added to
 * the canvas ({@code design:add-source}).
 */
@Path("/api/connections/{id}/catalog")
public class CatalogResource {

    /** @param notices what the designer should know about the catalog, such as a schema it does not show */
    public record Catalog(List<Table> tables, List<String> notices) {
    }

    /**
     * A table or view.
     *
     * @param name          its own name
     * @param qualifiedName the name it is found by: schema and name, or the name alone in a database
     *                      without schemas
     * @param type          {@code TABLE} or {@code VIEW}
     */
    public record Table(String name, List<String> qualifiedName, String type) {
    }

    @Inject
    TargetDatabases databases;

    @Inject
    Catalogs catalogs;

    @GET
    public Catalog catalog(@PathParam("id") String id) throws SQLException {
        SchemaPlus schema = catalogs.schema(databases.target(id));
        List<String> notices = new ArrayList<>();
        if (schema.subSchemas().get(SavedQuerySchema.NAME) != null) {
            notices.add(SavedQuerySchema.RESERVED);
        }
        List<Table> tables = new ArrayList<>();
        for (CatalogTable table : tables(schema)) {
            tables.add(new Table(table.name(), table.qualifiedName(), table.getJdbcTableType().jdbcName));
        }
        tables.sort(Comparator.comparing((Table t) -> t.name()).thenComparing(t -> String.join(".", t.qualifiedName())));
        return new Catalog(tables, notices);
    }

    /** The catalog's tables: those in the root, and those in each schema's sub-schema. */
    private static List<CatalogTable> tables(SchemaPlus schema) {
        List<CatalogTable> tables = new ArrayList<>();
        for (String name : schema.tables().getNames(LikePattern.any())) {
            tables.add((CatalogTable) schema.tables().get(name));
        }
        for (String sub : schema.subSchemas().getNames(LikePattern.any())) {
            if (schema.getParentSchema() == null && sub.equals(SavedQuerySchema.NAME)) {
                continue; // that name means the saved queries
            }
            tables.addAll(tables(schema.subSchemas().get(sub)));
        }
        return tables;
    }
}
