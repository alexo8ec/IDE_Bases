package com.nexodb.ui;

import com.nexodb.db.SchemaItem;
import com.nexodb.model.DatabaseType;

import javax.swing.Icon;
import java.awt.Color;
import java.util.Locale;

/**
 * Visual vocabulary used by the object explorer.
 *
 * The explorer deliberately keeps the same shapes for the same kind of
 * object, but changes the accent palette per engine.  This makes a MySQL,
 * PostgreSQL or SQL Server connection recognizable at a glance without
 * duplicating the tree implementation for every driver.
 */
final class DatabaseExplorerIcons {
    private DatabaseExplorerIcons() { }

    static Icon engine(DatabaseType type, int size) {
        return IconFactory.database(type == null ? DatabaseType.GENERIC : type, size);
    }

    static Icon object(DatabaseType type, SchemaItem.Kind kind, String detail, int size) {
        DatabaseType engine = type == null ? DatabaseType.GENERIC : type;
        String key = detail == null ? "" : detail.toLowerCase(Locale.ROOT);
        IconFactory.Kind icon = iconKind(kind, key);
        return IconFactory.of(icon, size, accent(engine, kind, key));
    }

    private static IconFactory.Kind iconKind(SchemaItem.Kind kind, String detail) {
        if (kind == null) return IconFactory.Kind.DATABASE;
        if (kind == SchemaItem.Kind.SERVER_CATEGORY) {
            return switch (detail) {
                case "databases", "storage", "tablespaces" -> IconFactory.Kind.DATABASE;
                case "programming", "database_diagrams", "synonyms" -> IconFactory.Kind.SQL;
                case "security", "database_security", "privileges", "constraints" -> IconFactory.Kind.KEY;
                case "server_objects", "administration", "configuration", "server_configuration" -> IconFactory.Kind.SETTINGS;
                case "agent", "jobs" -> IconFactory.Kind.PLAY;
                case "replication", "always_on", "publications", "subscriptions" -> IconFactory.Kind.COMPARE;
                case "xevent", "events" -> IconFactory.Kind.EVENT;
                case "query_store", "history" -> IconFactory.Kind.HISTORY;
                case "external_resources", "gridfs", "collections", "objects" -> IconFactory.Kind.FOLDER;
                default -> IconFactory.Kind.SCHEMA;
            };
        }
        return switch (kind) {
            case ROOT -> IconFactory.Kind.CONNECTIONS;
            case SCHEMA -> IconFactory.Kind.SCHEMA;
            case SERVER_CATEGORY -> IconFactory.Kind.SCHEMA;
            case TABLES, TABLE -> IconFactory.Kind.TABLE;
            case VIEWS, VIEW -> IconFactory.Kind.VIEW;
            case PROCEDURES, SYSTEM_PROCEDURES, PROCEDURE -> IconFactory.Kind.PROCEDURE;
            case FUNCTIONS, FUNCTION -> IconFactory.Kind.FUNCTION;
            case TRIGGERS, TRIGGER -> IconFactory.Kind.TRIGGER;
            case EVENTS, EVENT -> IconFactory.Kind.EVENT;
            case COLUMN -> IconFactory.Kind.COLUMN;
            case SERVER_ACTION -> actionKind(detail);
        };
    }

    private static IconFactory.Kind actionKind(String detail) {
        if (detail.contains("usuario") || detail.contains("rol") || detail.contains("login")) return IconFactory.Kind.USER;
        if (detail.contains("índice") || detail.contains("indice") || detail.contains("clave")) return IconFactory.Kind.KEY;
        if (detail.contains("trabaj") || detail.contains("alert") || detail.contains("operador")) return IconFactory.Kind.PLAY;
        if (detail.contains("evento") || detail.contains("xevent")) return IconFactory.Kind.EVENT;
        if (detail.contains("config") || detail.contains("administr")) return IconFactory.Kind.SETTINGS;
        return IconFactory.Kind.SQL;
    }

    private static Color accent(DatabaseType engine, SchemaItem.Kind kind, String detail) {
        // Engine palettes are based on the visual language in the reference
        // explorers: cool blues for catalog objects and a distinct accent for
        // programmable objects, administration and security.
        return switch (engine) {
            case MYSQL -> mysql(kind, detail);
            case MARIADB -> maria(kind, detail);
            case POSTGRESQL -> postgres(kind, detail);
            case SQLSERVER -> sqlServer(kind, detail);
            case ORACLE -> oracle(kind, detail);
            case SQLITE -> sqlite(kind, detail);
            case MONGODB -> mongo(kind, detail);
            default -> generic(kind, detail);
        };
    }

    private static Color mysql(SchemaItem.Kind kind, String detail) {
        if (kind == SchemaItem.Kind.TABLE || kind == SchemaItem.Kind.TABLES) return rgb(0x42B9F5);
        if (kind == SchemaItem.Kind.VIEW || kind == SchemaItem.Kind.VIEWS) return rgb(0xA875FF);
        if (kind == SchemaItem.Kind.PROCEDURE || kind == SchemaItem.Kind.PROCEDURES) return rgb(0xB88CFF);
        if (kind == SchemaItem.Kind.FUNCTION || kind == SchemaItem.Kind.FUNCTIONS) return rgb(0x19D5E8);
        if (kind == SchemaItem.Kind.TRIGGER || kind == SchemaItem.Kind.TRIGGERS) return rgb(0xFFC145);
        if (kind == SchemaItem.Kind.EVENT || kind == SchemaItem.Kind.EVENTS) return rgb(0xFF7272);
        if (detail.contains("security") || detail.contains("role") || detail.contains("privilege")) return rgb(0xB58AFF);
        if (detail.contains("replic")) return rgb(0x45B5FF);
        return rgb(0x79BFFF);
    }

    private static Color maria(SchemaItem.Kind kind, String detail) {
        if (kind == SchemaItem.Kind.TABLE || kind == SchemaItem.Kind.TABLES) return rgb(0x9CC6FF);
        if (kind == SchemaItem.Kind.VIEW || kind == SchemaItem.Kind.VIEWS) return rgb(0x48D3E3);
        if (kind == SchemaItem.Kind.PROCEDURE || kind == SchemaItem.Kind.PROCEDURES) return rgb(0xC98BFF);
        if (kind == SchemaItem.Kind.FUNCTION || kind == SchemaItem.Kind.FUNCTIONS) return rgb(0x2AA7FF);
        if (kind == SchemaItem.Kind.TRIGGER || kind == SchemaItem.Kind.TRIGGERS) return rgb(0xFFD447);
        if (kind == SchemaItem.Kind.EVENT || kind == SchemaItem.Kind.EVENTS) return rgb(0xFF6E78);
        if (detail.contains("storage") || detail.contains("motor")) return rgb(0x46D4A0);
        return rgb(0x8CC8FF);
    }

    private static Color postgres(SchemaItem.Kind kind, String detail) {
        if (kind == SchemaItem.Kind.TABLE || kind == SchemaItem.Kind.TABLES) return rgb(0x35B9ED);
        if (kind == SchemaItem.Kind.VIEW || kind == SchemaItem.Kind.VIEWS) return rgb(0x7EE35B);
        if (kind == SchemaItem.Kind.PROCEDURE || kind == SchemaItem.Kind.PROCEDURES) return rgb(0xD28BFF);
        if (kind == SchemaItem.Kind.FUNCTION || kind == SchemaItem.Kind.FUNCTIONS) return rgb(0x4CC6F4);
        if (kind == SchemaItem.Kind.TRIGGER || kind == SchemaItem.Kind.TRIGGERS) return rgb(0xFFAF44);
        if (kind == SchemaItem.Kind.EVENT || kind == SchemaItem.Kind.EVENTS) return rgb(0xF07070);
        if (detail.contains("schema")) return rgb(0xD988ED);
        if (detail.contains("domain")) return rgb(0xFF7FAF);
        if (detail.contains("extension")) return rgb(0x6EEB74);
        return rgb(0x71B8FF);
    }

    private static Color sqlServer(SchemaItem.Kind kind, String detail) {
        if (kind == SchemaItem.Kind.TABLE || kind == SchemaItem.Kind.TABLES) return rgb(0xC9D8E8);
        if (kind == SchemaItem.Kind.VIEW || kind == SchemaItem.Kind.VIEWS) return rgb(0xA783FF);
        if (kind == SchemaItem.Kind.PROCEDURE || kind == SchemaItem.Kind.PROCEDURES) return rgb(0xCF8AFF);
        if (kind == SchemaItem.Kind.FUNCTION || kind == SchemaItem.Kind.FUNCTIONS) return rgb(0x56B7FF);
        if (kind == SchemaItem.Kind.TRIGGER || kind == SchemaItem.Kind.TRIGGERS) return rgb(0xFFAF20);
        if (kind == SchemaItem.Kind.EVENT || kind == SchemaItem.Kind.EVENTS) return rgb(0xE77CC7);
        if (detail.contains("security") || detail.contains("credencial") || detail.contains("rol")) return rgb(0xFFD03D);
        if (detail.contains("agent") || detail.contains("trabaj")) return rgb(0x5DAEFF);
        return rgb(0x72C4FF);
    }

    private static Color sqlite(SchemaItem.Kind kind, String detail) {
        if (kind == SchemaItem.Kind.TABLE || kind == SchemaItem.Kind.TABLES) return rgb(0x38AFFF);
        if (kind == SchemaItem.Kind.VIEW || kind == SchemaItem.Kind.VIEWS) return rgb(0xB384FF);
        if (kind == SchemaItem.Kind.TRIGGER || kind == SchemaItem.Kind.TRIGGERS) return rgb(0xFFD43B);
        if (detail.contains("pragma") || detail.contains("config")) return rgb(0xE8B3FF);
        if (detail.contains("manten") || detail.contains("integridad")) return rgb(0x5FEA7A);
        return rgb(0x55C1FF);
    }

    private static Color oracle(SchemaItem.Kind kind, String detail) {
        if (kind == SchemaItem.Kind.TABLE || kind == SchemaItem.Kind.TABLES) return rgb(0xF26B5B);
        if (kind == SchemaItem.Kind.VIEW || kind == SchemaItem.Kind.VIEWS) return rgb(0xB985FF);
        if (kind == SchemaItem.Kind.PROCEDURE || kind == SchemaItem.Kind.PROCEDURES) return rgb(0xD58BFF);
        if (kind == SchemaItem.Kind.FUNCTION || kind == SchemaItem.Kind.FUNCTIONS) return rgb(0x48C7FF);
        if (kind == SchemaItem.Kind.TRIGGER || kind == SchemaItem.Kind.TRIGGERS) return rgb(0xFFB52E);
        if (detail.contains("package") || detail.contains("secuencia")) return rgb(0xF39A55);
        if (detail.contains("sinónimo") || detail.contains("synonym")) return rgb(0x63C9FF);
        if (detail.contains("job")) return rgb(0x63D88B);
        return rgb(0xA8B7D6);
    }

    private static Color mongo(SchemaItem.Kind kind, String detail) {
        if (kind == SchemaItem.Kind.TABLE || kind == SchemaItem.Kind.TABLES) return rgb(0x67D88C);
        if (kind == SchemaItem.Kind.VIEW || kind == SchemaItem.Kind.VIEWS) return rgb(0x73E78B);
        if (kind == SchemaItem.Kind.PROCEDURE || kind == SchemaItem.Kind.PROCEDURES) return rgb(0xBF8CFF);
        if (detail.contains("collection") || detail.contains("gridfs")) return rgb(0xFFD34E);
        if (detail.contains("stream")) return rgb(0xFF9D45);
        if (detail.contains("role") || detail.contains("usuario")) return rgb(0xFF9A42);
        return rgb(0x62D68C);
    }

    private static Color generic(SchemaItem.Kind kind, String detail) {
        if (kind == SchemaItem.Kind.TABLE || kind == SchemaItem.Kind.TABLES) return rgb(0x62B7FF);
        if (kind == SchemaItem.Kind.VIEW || kind == SchemaItem.Kind.VIEWS) return rgb(0xB18AFF);
        return rgb(0x8CA4BC);
    }

    private static Color rgb(int value) {
        return new Color((value >> 16) & 0xFF, (value >> 8) & 0xFF, value & 0xFF);
    }
}
