package com.nexodb.util;

import com.nexodb.model.DatabaseType;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Small offline catalogue used by the SQL editor hover help.  The catalogue is
 * intentionally curated instead of being scraped at runtime: it keeps the
 * editor responsive and works when the database or the internet is unavailable.
 */
public final class SqlKeywordHelp {
    public record Entry(String label, String summary, String syntax, String example, String source) {}

    private static final Map<String, Entry> COMMON = new LinkedHashMap<>();
    private static final Map<DatabaseType, Map<String, Entry>> DIALECTS = new LinkedHashMap<>();

    static {
        add("SELECT", "Recupera filas de una o varias tablas, vistas o subconsultas.",
                "SELECT columnas FROM tabla [WHERE condicion]", "SELECT nombre FROM clientes WHERE activo = 1;",
                "https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/SELECT.html");
        add("FROM", "Indica el origen de las filas que consulta una sentencia.",
                "FROM tabla [alias]", "SELECT * FROM productos p;",
                "https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/SELECT.html");
        add("WHERE", "Filtra filas antes de agrupar o devolver el resultado.",
                "WHERE condicion", "WHERE estado = 'ACTIVO' AND total > 0",
                "https://sqlite.org/lang_select.html");
        add("JOIN", "Combina filas relacionadas de dos fuentes usando una condicion ON.",
                "[INNER] JOIN tabla ON tabla_a.clave = tabla_b.clave", "JOIN clientes c ON c.id = v.id_cliente",
                "https://sqlite.org/lang_select.html");
        add("LEFT", "Con LEFT JOIN conserva todas las filas de la fuente izquierda aunque no haya coincidencia.",
                "LEFT JOIN tabla ON condicion", "LEFT JOIN pagos p ON p.venta_id = v.id",
                "https://sqlite.org/lang_select.html");
        add("GROUP", "Con GROUP BY forma grupos para calcular agregados por una o varias columnas.",
                "GROUP BY columna [, columna]", "GROUP BY sucursal_id",
                "https://sqlite.org/lang_select.html");
        add("ORDER", "Con ORDER BY ordena el resultado ascendente o descendentemente.",
                "ORDER BY columna [ASC|DESC]", "ORDER BY fecha DESC",
                "https://sqlite.org/lang_select.html");
        add("HAVING", "Filtra grupos despues de aplicar GROUP BY y las funciones agregadas.",
                "HAVING condicion_agregada", "HAVING COUNT(*) > 1",
                "https://sqlite.org/lang_select.html");
        add("INSERT", "Agrega una o varias filas a una tabla.",
                "INSERT INTO tabla (columnas) VALUES (valores)", "INSERT INTO clientes (nombre) VALUES ('Ana');",
                "https://sqlite.org/lang_insert.html");
        add("UPDATE", "Modifica columnas de las filas que cumplen la condicion indicada.",
                "UPDATE tabla SET columna = valor WHERE condicion", "UPDATE clientes SET activo = 0 WHERE id = 7;",
                "https://sqlite.org/lang_update.html");
        add("DELETE", "Elimina filas que cumplen la condicion indicada.",
                "DELETE FROM tabla WHERE condicion", "DELETE FROM sesiones WHERE expira < CURRENT_TIMESTAMP;",
                "https://sqlite.org/lang_delete.html");
        add("CREATE", "Inicia una sentencia de definicion de objetos, como CREATE TABLE o CREATE INDEX.",
                "CREATE TABLE tabla (...)", "CREATE TABLE clientes (id INTEGER PRIMARY KEY);",
                "https://sqlite.org/lang_createtable.html");
        add("ALTER", "Cambia la estructura de un objeto existente.",
                "ALTER TABLE tabla ...", "ALTER TABLE clientes ADD COLUMN telefono TEXT;",
                "https://sqlite.org/lang_altertable.html");
        add("DROP", "Elimina un objeto de la base de datos; usalo con cuidado.",
                "DROP TABLE [IF EXISTS] tabla", "DROP TABLE IF EXISTS tabla_temporal;",
                "https://sqlite.org/lang_droptable.html");
        add("CASE", "Devuelve resultados distintos segun condiciones ordenadas.",
                "CASE WHEN condicion THEN valor [ELSE valor] END", "CASE WHEN total >= 100 THEN 'VIP' ELSE 'NORMAL' END",
                "https://sqlite.org/lang_expr.html");
        add("COALESCE", "Devuelve el primer argumento que no sea NULL.",
                "COALESCE(expression1, expression2, ..., expressionN)", "COALESCE(telefono, celular, 'sin telefono')",
                "https://dev.mysql.com/doc/refman/8.4/en/comparison-operators.html#function_coalesce");
        add("NULLIF", "Devuelve NULL cuando sus dos expresiones son iguales; si no, devuelve la primera.",
                "NULLIF(expression1, expression2)", "NULLIF(total, 0)",
                "https://sqlite.org/lang_corefunc.html");
        add("CAST", "Convierte una expresion a otro tipo de datos.",
                "CAST(expression AS tipo)", "CAST(precio AS DECIMAL(12,2))",
                "https://sqlite.org/lang_expr.html");
        add("COUNT", "Cuenta filas o valores no nulos dentro de un grupo.",
                "COUNT(*) | COUNT(columna)", "COUNT(*) AS cantidad",
                "https://sqlite.org/lang_aggfunc.html");
        add("SUM", "Suma los valores no nulos de una expresion.", "SUM(expresion)", "SUM(total) AS ventas",
                "https://sqlite.org/lang_aggfunc.html");
        add("AVG", "Calcula el promedio de los valores no nulos.", "AVG(expresion)", "AVG(precio) AS promedio",
                "https://sqlite.org/lang_aggfunc.html");
        add("MIN", "Obtiene el menor valor de un grupo.", "MIN(expresion)", "MIN(fecha) AS primera_fecha",
                "https://sqlite.org/lang_aggfunc.html");
        add("MAX", "Obtiene el mayor valor de un grupo.", "MAX(expresion)", "MAX(fecha) AS ultima_fecha",
                "https://sqlite.org/lang_aggfunc.html");
        add("WITH", "Define una expresion de tabla comun (CTE) reutilizable dentro de una sentencia.",
                "WITH nombre AS (SELECT ...) SELECT ...", "WITH activos AS (SELECT * FROM clientes WHERE activo=1) SELECT * FROM activos;",
                "https://sqlite.org/lang_with.html");
        add("UNION", "Combina resultados compatibles y elimina duplicados; usa UNION ALL para conservarlos.",
                "SELECT ... UNION [ALL] SELECT ...", "SELECT id FROM clientes UNION SELECT id FROM proveedores;",
                "https://sqlite.org/lang_select.html");
        add("EXISTS", "Comprueba si una subconsulta devuelve al menos una fila.",
                "EXISTS (subconsulta)", "WHERE EXISTS (SELECT 1 FROM pagos p WHERE p.venta_id = v.id)",
                "https://sqlite.org/lang_expr.html");
        add("IN", "Comprueba si una expresion pertenece a una lista o al resultado de una subconsulta.",
                "expresion IN (valor1, valor2, ...)", "WHERE estado IN ('A', 'P');",
                "https://sqlite.org/lang_expr.html");
        add("BETWEEN", "Comprueba si un valor esta dentro de un rango inclusivo.",
                "expresion BETWEEN minimo AND maximo", "WHERE total BETWEEN 10 AND 100",
                "https://sqlite.org/lang_expr.html");
        add("LIKE", "Compara texto con comodines: % representa cualquier cantidad y _ un caracter.",
                "expresion LIKE patron", "WHERE nombre LIKE '%empresa%';",
                "https://sqlite.org/lang_expr.html");
        add("IS", "Compara con NULL o con valores booleanos mediante expresiones como IS NULL.",
                "expresion IS [NOT] NULL", "WHERE fecha_baja IS NULL",
                "https://sqlite.org/lang_expr.html");
        add("OVER", "Define la ventana usada por una funcion analitica o de ventana.",
                "funcion(...) OVER (PARTITION BY ... ORDER BY ...)", "ROW_NUMBER() OVER (PARTITION BY cliente_id ORDER BY fecha DESC)",
                "https://sqlite.org/windowfunctions.html");
        add("LIMIT", "Limita la cantidad de filas devueltas; la forma exacta depende del motor.",
                "LIMIT cantidad [OFFSET desplazamiento]", "LIMIT 50 OFFSET 100",
                "https://dev.mysql.com/doc/refman/8.4/en/select.html");
        add("OFFSET", "Omite una cantidad de filas antes de devolver el resultado.",
                "OFFSET desplazamiento", "LIMIT 50 OFFSET 100",
                "https://dev.mysql.com/doc/refman/8.4/en/select.html");

        add(DatabaseType.MYSQL, "IFNULL", "Reemplaza NULL por el segundo argumento.", "IFNULL(expresion, reemplazo)", "IFNULL(telefono, 'N/D')",
                "https://dev.mysql.com/doc/refman/8.4/en/control-flow-functions.html#function_ifnull");
        add(DatabaseType.MARIADB, "IFNULL", "Reemplaza NULL por el segundo argumento.", "IFNULL(expresion, reemplazo)", "IFNULL(telefono, 'N/D')",
                "https://mariadb.com/kb/en/ifnull/");
        add(DatabaseType.MYSQL, "AUTO_INCREMENT", "Hace que el motor genere automaticamente el siguiente valor numerico de una columna.",
                "id BIGINT AUTO_INCREMENT PRIMARY KEY", "CREATE TABLE t (id BIGINT AUTO_INCREMENT PRIMARY KEY);",
                "https://dev.mysql.com/doc/refman/8.4/en/example-auto-increment.html");
        add(DatabaseType.MYSQL, "LAST_INSERT_ID", "Devuelve el ultimo valor AUTO_INCREMENT generado en esta conexion.",
                "LAST_INSERT_ID()", "SELECT LAST_INSERT_ID();",
                "https://dev.mysql.com/doc/refman/8.4/en/information-functions.html#function_last-insert-id");
        add(DatabaseType.ORACLE, "NVL", "Reemplaza NULL por el valor indicado.", "NVL(expr1, expr2)", "NVL(comision, 0)",
                "https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/NVL.html");
        add(DatabaseType.ORACLE, "NVL2", "Devuelve un valor si la expresion no es NULL y otro si es NULL.", "NVL2(expr1, expr2, expr3)", "NVL2(email, 'SI', 'NO')",
                "https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/NVL2.html");
        add(DatabaseType.ORACLE, "ROWNUM", "Pseudocolumna que indica el orden en que Oracle selecciona una fila.", "ROWNUM <= cantidad", "WHERE ROWNUM <= 10",
                "https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/ROWNUM-Pseudocolumn.html");
        add(DatabaseType.ORACLE, "DUAL", "Tabla de una fila usada para evaluar expresiones en Oracle.", "SELECT expresion FROM DUAL", "SELECT SYSDATE FROM DUAL;",
                "https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/Selecting-from-the-DUAL-Table.html");
        add(DatabaseType.SQLITE, "STRFTIME", "Formatea o extrae partes de una fecha usando los modificadores de SQLite.", "strftime(formato, fecha)", "strftime('%Y-%m', fecha_creacion)",
                "https://sqlite.org/lang_datefunc.html");
        add(DatabaseType.SQLITE, "PRAGMA", "Lee o cambia una opcion especifica del motor SQLite.", "PRAGMA nombre = valor", "PRAGMA foreign_keys = ON;",
                "https://sqlite.org/pragma.html");
        add(DatabaseType.SQLITE, "WITHOUT", "En WITHOUT ROWID la tabla usa su clave primaria como estructura principal.", "CREATE TABLE ... WITHOUT ROWID", "CREATE TABLE t (id TEXT PRIMARY KEY) WITHOUT ROWID;",
                "https://sqlite.org/withoutrowid.html");
        add(DatabaseType.MONGODB, "$MATCH", "Filtra documentos dentro de un pipeline de agregacion MongoDB.", "$match: { campo: valor }", "{ $match: { activo: true } }",
                "https://www.mongodb.com/docs/manual/reference/operator/aggregation/match/");
        add(DatabaseType.MONGODB, "$GROUP", "Agrupa documentos y calcula acumulaciones dentro de un pipeline.", "$group: { _id: expresion, total: { $sum: 1 } }", "{ $group: { _id: '$estado', total: { $sum: 1 } } }",
                "https://www.mongodb.com/docs/manual/reference/operator/aggregation/group/");
        add(DatabaseType.MONGODB, "$LOOKUP", "Combina documentos con otra coleccion, equivalente conceptual a una relacion.", "$lookup: { from, localField, foreignField, as }", "{ $lookup: { from: 'clientes', localField: 'clienteId', foreignField: '_id', as: 'cliente' } }",
                "https://www.mongodb.com/docs/manual/reference/operator/aggregation/lookup/");
        add(DatabaseType.MONGODB, "$PROJECT", "Selecciona, oculta o calcula campos en cada documento del pipeline.", "$project: { campo: 1 }", "{ $project: { nombre: 1, _id: 0 } }",
                "https://www.mongodb.com/docs/manual/reference/operator/aggregation/project/");
    }

    private SqlKeywordHelp() {}

    private static void add(String key, String summary, String syntax, String example, String source) {
        COMMON.put(key.toUpperCase(Locale.ROOT), new Entry(key, summary, syntax, example, source));
    }

    private static void add(DatabaseType dialect, String key, String summary, String syntax, String example, String source) {
        DIALECTS.computeIfAbsent(dialect, ignored -> new LinkedHashMap<>())
                .put(key.toUpperCase(Locale.ROOT), new Entry(key, summary, syntax, example, source));
    }

    public static Entry find(String token, DatabaseType dialect) {
        if (token == null || token.isBlank()) return null;
        String key = token.trim();
        if ((key.startsWith("`") && key.endsWith("`")) || (key.startsWith("\"") && key.endsWith("\""))) {
            key = key.substring(1, key.length() - 1);
        }
        key = key.toUpperCase(Locale.ROOT);
        Map<String, Entry> specific = DIALECTS.get(dialect == null ? DatabaseType.GENERIC : dialect);
        Entry entry = specific == null ? null : specific.get(key);
        return entry == null ? COMMON.get(key) : entry;
    }

    public static String tooltip(String token, DatabaseType dialect) {
        Entry entry = find(token, dialect);
        if (entry == null) return null;
        return "<html><div style='width:430px'><b style='font-size:14px'>" + escape(entry.label()) + "</b>"
                + "<br><br>" + escape(entry.summary())
                + "<br><br><b>Sintaxis:</b> <code>" + escape(entry.syntax()) + "</code>"
                + "<br><b>Ejemplo:</b> <code>" + escape(entry.example()) + "</code>"
                + "<br><br><span style='color:#6b7280'>Fuente oficial: " + escape(host(entry.source())) + "</span></div></html>";
    }

    private static String host(String url) {
        try { return java.net.URI.create(url).getHost(); } catch (RuntimeException ignored) { return url; }
    }

    private static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
