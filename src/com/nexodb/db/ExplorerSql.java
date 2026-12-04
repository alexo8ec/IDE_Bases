package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/** SQL drafts for actions that must be reviewed in the query editor. */
public final class ExplorerSql {
    private static final Set<String> MYSQL_SYSTEM_SCHEMAS = Set.of("mysql", "information_schema", "performance_schema", "sys");

    private ExplorerSql() {}

    public static boolean userDatabase(String name) {
        return name != null && !name.isBlank() && !MYSQL_SYSTEM_SCHEMAS.contains(name.toLowerCase(java.util.Locale.ROOT));
    }

    public static boolean supportsRename(DatabaseType type) {
        return type != DatabaseType.MONGODB && type != DatabaseType.GENERIC;
    }

    public static String renameTable(DatabaseType type, SchemaItem table, String newName) {
        if (table.kind() != SchemaItem.Kind.TABLE || !supportsRename(type)) throw new IllegalArgumentException("Tipo de tabla no compatible.");
        String quotedName = identifier(type, newName);
        if (type == DatabaseType.SQLSERVER) {
            String qualified = identifier(type, table.schema()) + "." + identifier(type, table.name());
            return "EXEC " + identifier(type, table.catalog()) + ".sys.sp_rename "
                    + unicodeLiteral(qualified) + ", " + unicodeLiteral(newName) + ", N'OBJECT';";
        }
        String namespace = switch (type) {
            case MYSQL, MARIADB -> identifier(type, StoredObjectService.namespace(table));
            case SNOWFLAKE -> identifier(type, table.catalog()) + "." + identifier(type, table.schema());
            case SQLITE -> "\"main\"";
            default -> identifier(type, table.schema());
        };
        String current = namespace + "." + identifier(type, table.name());
        if (SqlBackupService.supported(type)) return "RENAME TABLE " + current + " TO " + namespace + "." + quotedName + ";";
        return "ALTER TABLE " + current + " RENAME TO " + quotedName + ";";
    }

    public static String databaseOperations(String database, List<SqlBackupService.ObjectInfo> objects, boolean dropObjects) {
        if (!userDatabase(database)) throw new IllegalArgumentException("Selecciona una base de usuario.");
        String namespace = SqlBackupService.quote(database) + ".";
        if (!dropObjects) {
            return objects.stream().filter(object -> object.kind() == SqlBackupService.Kind.TABLE)
                    .map(object -> "TRUNCATE TABLE " + namespace + SqlBackupService.quote(object.name()) + ";")
                    .collect(java.util.stream.Collectors.joining("\n"));
        }
        List<SqlBackupService.ObjectInfo> order = new ArrayList<>(objects);
        order.sort(Comparator.comparingInt(object -> switch (object.kind()) {
            case EVENT, TRIGGER -> 0;
            case VIEW -> 1;
            case PROCEDURE, FUNCTION -> 2;
            case TABLE -> 3;
        }));
        return order.stream().map(object -> "DROP " + object.kind() + " " + namespace
                + SqlBackupService.quote(object.name()) + ";").collect(java.util.stream.Collectors.joining("\n"));
    }

    public static String identifier(DatabaseType type, String name) {
        if (name == null || name.isBlank() || name.indexOf('\0') >= 0) throw new IllegalArgumentException("Nombre de objeto inválido.");
        return switch (type) {
            case MYSQL, MARIADB -> SqlBackupService.quote(name);
            case SQLSERVER -> StoredObjectService.quoteSqlServer(name);
            default -> "\"" + name.replace("\"", "\"\"") + "\"";
        };
    }

    private static String unicodeLiteral(String value) {
        return "N'" + value.replace("'", "''") + "'";
    }
}
