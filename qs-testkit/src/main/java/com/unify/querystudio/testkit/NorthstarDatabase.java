package com.unify.querystudio.testkit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The prototype's Northstar Commerce sample data as a SQLite file, built from
 * {@code testkit/northstar.json}. Dates are stored as ISO-8601 text and booleans
 * as 0/1, as SQLite applications normally store them. {@link NorthstarPostgres} loads the same
 * data into PostgreSQL.
 */
public final class NorthstarDatabase {

    private static final String RESOURCE = "/testkit/northstar.json";

    private NorthstarDatabase() {
    }

    /** Generate the two local demo files from the repository root or in a supplied directory. */
    public static void main(String[] args) throws SQLException {
        Path directory = Path.of(args.length == 0 ? "samples" : args[0]).toAbsolutePath();
        System.out.println(createIfMissing(directory.resolve("northstar.db")));
        Path archive = directory.resolve("northstar-secondary.db");
        if (Files.notExists(archive)) {
            create(archive);
            // Uploads are identified by file contents. Distinguish the archive without changing its rows.
            try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + archive);
                 var statement = c.createStatement()) {
                statement.execute("PRAGMA user_version = 1");
            }
        }
        System.out.println(archive);
    }

    /** Creates the database at {@code file}, replacing any file already there. */
    public static Path create(Path file) {
        try {
            Files.deleteIfExists(file);
            Files.createDirectories(file.toAbsolutePath().getParent());
            try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath())) {
                load(c, Flavour.SQLITE);
            }
            return file;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (SQLException e) {
            throw new IllegalStateException("Could not create the Northstar database at " + file, e);
        }
    }

    /** How one database stores the sample's field types: its column types and its values. */
    enum Flavour {
        /** Dates as ISO-8601 text and booleans as 0/1, as SQLite applications normally store them. */
        SQLITE("INTEGER", "DATE", "BOOLEAN", "TEXT"),
        /** PostgreSQL's own types. */
        POSTGRES("integer", "date", "boolean", "text");

        private final String number;
        private final String date;
        private final String bool;
        private final String text;

        Flavour(String number, String date, String bool, String text) {
            this.number = number;
            this.date = date;
            this.bool = bool;
            this.text = text;
        }

        String columnType(String fieldType) {
            return switch (fieldType) {
                case "number" -> number;
                case "date" -> date;
                case "boolean" -> bool;
                default -> text;
            };
        }

        Object value(JsonNode v, String fieldType) {
            if (v == null || v.isNull()) return null;
            if (this == POSTGRES && fieldType.equals("date")) return LocalDate.parse(v.asText());
            if (v.isBoolean()) return this == SQLITE ? (v.asBoolean() ? 1 : 0) : (Object) v.asBoolean();
            if (v.isIntegralNumber()) return v.asLong();
            if (v.isNumber()) return v.asDouble();
            return v.asText();
        }
    }

    /** Creates the sample's tables, keys and rows in the database {@code c} is connected to, in one transaction. */
    static void load(Connection c, Flavour flavour) throws IOException, SQLException {
        JsonNode data = read();
        c.setAutoCommit(false);
        for (JsonNode table : referencedFirst(data.get("tables"), data.get("relationships"))) {
            createTable(c, table, data.get("relationships"), flavour);
            insertRows(c, table, flavour);
        }
        c.commit();
    }

    /** The tables, each after the tables its foreign keys reference (PostgreSQL checks them as they are made). */
    private static List<JsonNode> referencedFirst(JsonNode tables, JsonNode relationships) {
        List<JsonNode> ordered = new ArrayList<>();
        Set<String> made = new HashSet<>();
        while (ordered.size() < tables.size()) {
            for (JsonNode table : tables) {
                String name = table.get("name").asText();
                boolean ready = !made.contains(name);
                for (JsonNode r : relationships) {
                    ready &= !r.get("toTable").asText().equals(name) || made.contains(r.get("fromTable").asText());
                }
                if (ready) {
                    ordered.add(table);
                    made.add(name);
                }
            }
        }
        return ordered;
    }

    /** Creates the database only if {@code file} does not exist. */
    public static Path createIfMissing(Path file) {
        return Files.exists(file) ? file : create(file);
    }

    private static JsonNode read() throws IOException {
        try (InputStream in = NorthstarDatabase.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Missing resource " + RESOURCE);
            }
            return new ObjectMapper().readTree(in);
        }
    }

    private static void createTable(Connection c, JsonNode table, JsonNode relationships, Flavour flavour) throws SQLException {
        String name = table.get("name").asText();
        List<String> columns = new ArrayList<>();
        for (JsonNode f : table.get("fields")) {
            String type = flavour.columnType(f.get("type").asText());
            columns.add(quote(f.get("name").asText()) + " " + type + (f.path("primaryKey").asBoolean() ? " PRIMARY KEY" : ""));
        }
        for (JsonNode r : relationships) {
            if (r.get("toTable").asText().equals(name)) {
                columns.add("FOREIGN KEY (" + quote(r.get("toField").asText()) + ") REFERENCES "
                        + quote(r.get("fromTable").asText()) + " (" + quote(r.get("fromField").asText()) + ")");
            }
        }
        c.createStatement().execute("CREATE TABLE " + quote(name) + " (" + String.join(", ", columns) + ")");
    }

    private static void insertRows(Connection c, JsonNode table, Flavour flavour) throws SQLException {
        List<String> fields = new ArrayList<>();
        List<String> types = new ArrayList<>();
        table.get("fields").forEach(f -> {
            fields.add(f.get("name").asText());
            types.add(f.get("type").asText());
        });
        String sql = "INSERT INTO " + quote(table.get("name").asText()) + " VALUES (" + "?, ".repeat(fields.size() - 1) + "?)";
        try (PreparedStatement insert = c.prepareStatement(sql)) {
            for (JsonNode row : table.get("rows")) {
                for (int i = 0; i < fields.size(); i++) {
                    insert.setObject(i + 1, flavour.value(row.get(fields.get(i)), types.get(i)));
                }
                insert.addBatch();
            }
            insert.executeBatch();
        }
    }

    private static String quote(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }
}
