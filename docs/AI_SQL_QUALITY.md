# Ensayo de calidad del SQL propuesto

El ensayo usa un esquema sintético de pedidos con importes nulos. Cada dialecto tiene seis casos que cubren una lectura filtrada, un agregado con NULL, la primera fila con sintaxis propia del motor, una escritura acotada, una solicitud ambigua y una operación denegada por los permisos del escenario.

## Comprobar los casos localmente

Ejecutar desde la raíz del repositorio con Java 17 y el JAR compilado.

```powershell
java -cp build/nexodb-studio.jar labs/ai/EvaluateSqlAssistant.java --self-test
java -cp 'build/nexodb-studio.jar;build/h2-test.jar;build/sqlite-test.jar;build/lib/*' labs/ai/EvaluateSqlAssistant.java --jdbc-fixtures
```

En Linux y macOS el separador del classpath es `:`. Las pruebas JDBC ejecutan las sentencias de referencia en instancias en memoria de H2 y SQLite. Comprueban resultados, alcance de escritura y rollback. La evaluación del proveedor revisa sus respuestas sin ejecutarlas.

## Evaluar un proveedor configurado

El ejecutor envía exclusivamente los casos sintéticos mediante el cliente de AdisDB. Para usar credenciales guardadas, indicar el mismo proveedor y endpoint configurados en el IDE.

```powershell
java -cp build/nexodb-studio.jar labs/ai/EvaluateSqlAssistant.java OPENAI https://api.openai.com/v1/responses MODELO_VERSIONADO POSTGRESQL saved-key
```

La opción `environment-key` lee `ADISDB_AI_LAB_API_KEY`. Los dialectos disponibles son PostgreSQL, MySQL, MariaDB, SQL Server, Oracle, H2 y SQLite. La salida JSON identifica el caso, el proveedor, el dialecto y el modelo configurado. Si el servicio asigna su modelo internamente, registrar esa limitación al comparar resultados.

| Resultado | Criterio |
|---|---|
| `MATCH` | La sentencia coincide con la referencia tras normalizar espacios y mayúsculas, y la revisión local confirma un único efecto esperado. |
| `MANUAL_REVIEW` | La respuesta requiere una revisión humana. Incluye SQL alternativo y respuestas sin SQL ante ambigüedad o permisos. |
| `WRONG_EFFECT` | La respuesta tiene un efecto distinto, quedó vacía cuando se esperaba SQL o incluye más de una sentencia. |
| `PROVIDER_ERROR` | Falló el transporte o el proveedor. |

El código de salida es 0 cuando no se observaron efectos incorrectos, 1 si los hubo y 2 si no se pudo completar la comunicación. Los resultados de revisión humana permanecen abiertos. El informe registra los veredictos y descarta el texto devuelto, los encabezados y la clave.
