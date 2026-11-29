package com.nexodb.db;

import com.nexodb.model.DatabaseType;
import java.nio.file.*;
import java.sql.DriverManager;
import java.util.*;

/** Covers dependency validation and reversible migration execution. */
public final class AdvancedMigrationServiceTest {
    public static void main(String[] args)throws Exception{
        Path folder=Files.createTempDirectory("adisdb-advanced-migrations-");
        try(var connection=DriverManager.getConnection("jdbc:h2:mem:advanced_migrations;DB_CLOSE_DELAY=-1")){
            Files.writeString(folder.resolve("V1__crear_clientes.sql"),"CREATE TABLE clientes(id INT PRIMARY KEY, nombre VARCHAR(100));\n");
            Files.writeString(folder.resolve("V1__crear_clientes.down.sql"),"DROP TABLE clientes;\n");
            Files.writeString(folder.resolve("V2__dato_inicial.sql"),"-- depends: V1\nINSERT INTO clientes VALUES (1, 'Ana');\n");
            Files.writeString(folder.resolve("V2__dato_inicial.down.sql"),"DELETE FROM clientes WHERE id=1;\n");
            var validation=MigrationService.validate(connection,DatabaseType.H2,folder);
            equal(true,validation.executable());equal(0L,validation.issues().stream().filter(i->i.severity()==MigrationService.Severity.ERROR).count());
            equal(2,MigrationService.migrate(connection,DatabaseType.H2,folder,()->false).applied());
            var rollback=MigrationService.rollback(connection,DatabaseType.H2,folder,"2",()->false);
            equal("2",rollback.version());
            try(var rows=connection.createStatement().executeQuery("SELECT COUNT(*) FROM clientes")){rows.next();equal(0,rows.getInt(1));}
            equal(MigrationService.Status.PENDING,MigrationService.plan(connection,DatabaseType.H2,folder).get(1).status());
            Files.delete(folder.resolve("V1__crear_clientes.down.sql"));
            var warning=MigrationService.validate(connection,DatabaseType.H2,folder);
            if(warning.issues().stream().noneMatch(i->i.severity()==MigrationService.Severity.WARNING))throw new AssertionError("Missing reversibility warning");
        } finally { try(var files=Files.walk(folder)){for(Path file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);} }
        System.out.println("AdvancedMigrationServiceTest: OK (dependencies, preview validation and reversible rollback)");
    }
    private static void equal(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError("Expected "+expected+" got "+actual);}
}
