package com.nexodb.db;

import com.nexodb.model.DatabaseType;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Oracle multitenant inventory and reviewed PDB state changes on a dedicated connection. */
public final class OracleContainer {
    public record Context(String database, int id, String container, String service, String user, String schema) {
        public boolean root() { return id == 1 && "CDB$ROOT".equals(container); }
        boolean sameDatabaseAndUser(Context other) {
            return id == other.id && database.equals(other.database) && container.equals(other.container)
                    && service.equals(other.service) && user.equals(other.user);
        }
    }
    public record Pdb(int id, String name, String guid, String openMode, String restricted) {
        public boolean manageable() { return id > 2 && !guid.isBlank(); }
    }
    public record Inventory(Context context, List<Pdb> databases, List<String> roles, boolean visibilityLimited) {
        public Inventory {
            databases = List.copyOf(databases);
            roles = List.copyOf(roles);
        }
    }
    public enum Action {
        OPEN_READ_WRITE("OPEN READ WRITE", "MOUNTED", "READ WRITE"),
        OPEN_READ_ONLY("OPEN READ ONLY", "MOUNTED", "READ ONLY"),
        CLOSE("CLOSE IMMEDIATE", "", "MOUNTED");

        private final String clause;
        private final String required;
        private final String destination;

        Action(String clause, String required, String destination) {
            this.clause = clause;
            this.required = required;
            this.destination = destination;
        }

        public boolean accepts(Pdb pdb) {
            return pdb.manageable() && (this == CLOSE
                    ? List.of("READ WRITE", "READ ONLY").contains(pdb.openMode())
                    : required.equals(pdb.openMode()));
        }
    }
    public record Review(Context context, Pdb pdb, List<String> roles, Action action) {
        public Review { roles = List.copyOf(roles); }
        public String sql() { return "ALTER PLUGGABLE DATABASE " + identifier(pdb.name()) + " " + action.clause; }
    }

    private OracleContainer() {}

    static Context context(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.setQueryTimeout(8);
            try (var rows = statement.executeQuery("""
                    SELECT SYS_CONTEXT('USERENV','DB_UNIQUE_NAME'), SYS_CONTEXT('USERENV','CON_ID'),
                           SYS_CONTEXT('USERENV','CON_NAME'), SYS_CONTEXT('USERENV','SERVICE_NAME'),
                           SYS_CONTEXT('USERENV','SESSION_USER'), SYS_CONTEXT('USERENV','CURRENT_SCHEMA')
                    FROM DUAL
                    """)) {
                if (!rows.next()) throw new SQLException("No se pudo identificar el contenedor de Oracle.");
                int id = rows.getInt(2);
                return new Context(required(rows, 1), id, required(rows, 3), required(rows, 4),
                        required(rows, 5), required(rows, 6));
            }
        }
    }

    public static Inventory inspect(JdbcSession origin) throws SQLException {
        requireOracle(origin);
        Context selected = context(origin.connection());
        try (var auxiliary = origin.openAuxiliary(true)) {
            var current = inspectSession(auxiliary);
            if (!selected.equals(current.context())) throw new SQLException("Cambió el contexto de Oracle al abrir la conexión auxiliar.");
            return current;
        }
    }

    private static Inventory inspectSession(JdbcSession session) throws SQLException {
        var context = context(session.connection());
        var roles = NativeScalarSignatures.readerIdentity(session);
        if (!context.root()) {
            return new Inventory(context, List.of(new Pdb(context.id(), context.container(), "", "—", "—")), roles, false);
        }
        List<Pdb> result = new ArrayList<>();
        try (var statement = session.connection().createStatement()) {
            statement.setQueryTimeout(10);
            try (var rows = statement.executeQuery("SELECT con_id, name, RAWTOHEX(guid), open_mode, restricted FROM v$pdbs ORDER BY con_id")) {
                while (rows.next()) result.add(new Pdb(rows.getInt(1), required(rows, 2),
                        Objects.toString(rows.getString(3), ""), required(rows, 4), Objects.toString(rows.getString(5), "—")));
            }
        } catch (SQLException failure) {
            if (failure.getErrorCode() != 942 && failure.getErrorCode() != 1031) throw failure;
            return new Inventory(context, List.of(), roles, true);
        }
        return new Inventory(context, result, roles, false);
    }

    public static Review review(Inventory inventory, Pdb selected, Action action) {
        if (!inventory.context().root() || !inventory.databases().contains(selected) || !action.accepts(selected))
            throw new IllegalArgumentException("Selecciona una PDB administrable y un cambio válido desde CDB$ROOT.");
        identifier(selected.name());
        return new Review(inventory.context(), selected, inventory.roles(), action);
    }

    public static Pdb apply(JdbcSession origin, Review approval) throws SQLException {
        requireOracle(origin);
        if (!approval.context().root() || !approval.action().accepts(approval.pdb()))
            throw new SQLException("La aprobación requiere CDB$ROOT y una PDB administrable.");
        if (!approval.context().equals(context(origin.connection())))
            throw new SQLException("Cambió el contexto del editor. Revisa de nuevo la operación.");
        try (var auxiliary = origin.openAuxiliary(false)) {
            var observed = inspectSession(auxiliary);
            if (!observed.context().equals(approval.context()) || !observed.roles().equals(approval.roles())
                    || !observed.databases().contains(approval.pdb()))
                throw new SQLException("Cambió la identidad, el rol o el estado de la PDB. Revisa de nuevo la operación.");
            try (var statement = auxiliary.connection().createStatement()) {
                statement.setQueryTimeout(60);
                statement.execute(approval.sql());
            }
            return inspectSession(auxiliary).databases().stream()
                    .filter(pdb -> pdb.guid().equals(approval.pdb().guid()))
                    .filter(pdb -> pdb.openMode().equals(approval.action().destination))
                    .findFirst().orElseThrow(() -> new SQLException("Oracle recibió el cambio, pero el estado final de la PDB no se pudo verificar."));
        }
    }

    static void requireOracle(JdbcSession session) throws SQLException {
        if (session.effectiveType() != DatabaseType.ORACLE) throw new SQLException("Esta herramienta requiere Oracle.");
    }

    static String identifier(String name) {
        if (!name.matches("[A-Za-z][A-Za-z0-9_$#]{0,127}"))
            throw new IllegalArgumentException("Nombre de Oracle fuera del alcance de esta operación: " + name);
        return "\"" + name + "\"";
    }

    private static String required(ResultSet rows, int column) throws SQLException {
        String value = rows.getString(column);
        if (value == null || value.isBlank()) throw new SQLException("Oracle no devolvió una identidad completa de conexión.");
        return value;
    }
}
