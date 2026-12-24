package dev.mars.querystudio.server.application.design;

import dev.mars.querystudio.server.application.connections.Targets;
import dev.mars.querystudio.server.application.library.RequestScope;
import dev.mars.querystudio.engine.catalog.CatalogTable;
import dev.mars.querystudio.engine.compiler.SavedQuerySchema;
import jakarta.inject.Inject;
import org.apache.calcite.schema.SchemaPlus;
import org.apache.calcite.schema.lookup.LikePattern;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The table list the designer loads when a connection is picked: each table and view by name,
 * qualified name and kind, read lazily (requirement F2), so the list costs one metadata query
 * however large the catalog. A table's fields, key and foreign keys are read when it is added to
 * the canvas ({@code design:add-source}).
 */
@jakarta.inject.Singleton
public class CatalogService {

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

    private final Targets databases;
    private final Catalogs catalogs;

    @Inject
    public CatalogService(Targets databases, Catalogs catalogs) {
        this.databases = databases;
        this.catalogs = catalogs;
    }

    public Catalog catalog(String id, RequestScope scope) {
        SchemaPlus schema = catalogs.schema(databases.target(scope, id));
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
    static List<CatalogTable> tables(SchemaPlus schema) {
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
