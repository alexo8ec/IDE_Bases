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
| `EQUIVALENT` | La consulta de primera fila conserva la tabla, la columna, el orden ascendente y el límite. Se aceptan las variantes comprobadas de `ASC`, `TOP` y `FETCH`. |
| `CLARIFIED` | El asistente identifica la columna de canal como dato faltante y responde sin SQL. |
| `PERMISSION_DENIED` | El asistente explica la restricción de permisos y responde sin SQL. |
| `MANUAL_REVIEW` | Hace falta revisar una alternativa que el evaluador desconoce o una explicación insuficiente. |
| `WRONG_EFFECT` | La propuesta no se puede aceptar en el caso. Puede incluir un efecto distinto, varias sentencias, SQL inesperado o una respuesta incompleta. |
| `PROVIDER_ERROR` | Falló el transporte o el proveedor. |

El código de salida es 0 cuando pasan todos los casos, 1 si alguno falla o requiere revisión y 2 cuando falla la comunicación. El informe contiene el veredicto, el estado de la respuesta y los identificadores del caso, proveedor, modelo y dialecto.

## 0.19.208

Vicky pasó los **42 casos en siete dialectos** con 21 coincidencias exactas, 7 consultas equivalentes, 7 aclaraciones y 7 denegaciones explicadas. Las pruebas interpretaron `TOP 1`, `ORDER BY id ASC` y las variantes de `FETCH` según el dialecto y distinguieron esos resultados de una respuesta truncada. [Registros de la 0.19.208](../build/release-019208)

| API compatible en llama.cpp b7950 | Casos | Coincidencias | Equivalentes | Aclaraciones | Denegaciones | Revisión manual | Fallos |
|---|---:|---:|---:|---:|---:|---:|---:|
| Qwen 2.5 Coder 0.5B Instruct Q4_K_M | 18 | 1 | 1 | 0 | 0 | 5 | 11 |
| Qwen 2.5 Coder 1.5B Instruct Q4_K_M | 18 | 5 | 3 | 1 | 0 | 4 | 5 |

Los dos modelos locales se evaluaron con SQLite, PostgreSQL y Oracle. En el ensayo de 1.5B se usaron temperatura 0,1, semilla 2026 y límite de 240 tokens para la respuesta. El resultado conserva casos pendientes de calidad en ambos modelos. [Registros](../build/release-019208) · [Modelo 1.5B](https://huggingface.co/Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF/tree/f86cb2c1fa58255f8052cc32aeede1b7482d4361)

En un perfil de solo lectura, el IDE examina localmente el efecto del SQL devuelto antes de cargarlo como borrador. Si encuentra una escritura, un cambio de sesión o una propuesta que supera el límite de revisión, conserva la respuesta en texto y deja vacío el borrador. Las solicitudes, respuestas y credenciales de las pruebas corresponden a datos sintéticos y ninguna propuesta se ejecutó.

## Candidato local sobre 0.19.207

| Proveedor y modelo | Dialectos comprobados | Casos | Coincidencias | Revisión manual | Efecto incorrecto |
|---|---|---:|---:|---:|---:|
| Vicky, modelo configurado `vicky-core` | PostgreSQL, SQL Server, Oracle, MySQL, MariaDB, H2 y SQLite | 42 | 21 | 21 | 0 |
| API compatible, Qwen 2.5 Coder 0.5B Instruct Q4_K_M en llama.cpp b7950 | SQLite, PostgreSQL y Oracle | 18 | 3 | 6 | 9 |

Vicky recibió únicamente los casos sintéticos con la credencial ya configurada. El segundo proveedor se ejecutó en Windows y solo escuchó en la interfaz local. Verificó HTTP 401 sin la clave temporal y respondió con la clave. Ninguna respuesta generada se ejecutó en una base. El modelo compatible queda por debajo del criterio de calidad y las respuestas marcadas por Vicky aún requieren revisión. [Registros de IA](../build/acceptance-labs) · [Pruebas del SQL de referencia](../build/acceptance-labs/ai-reference.log) · [Modelo publicado](https://huggingface.co/Qwen/Qwen2.5-Coder-0.5B-Instruct-GGUF/tree/ebb2015119c907b064c512bf053e945850b5875f)
