# Data Compare — estado

Database DevOps compara estructura entre base, repositorio y espacio local, con revisión de tres vías y selección explícita de cambios.

**Comparar tablas o consultas** permite reutilizar el mapeo y guardar un informe. Los resultados pueden proceder de tablas o consultas SELECT. Cuando un lado supera el límite, el informe distingue las ausencias comprobadas de las que quedan sin determinar.

## Comparar resultados ya cargados

Desde el menú de un resultado, elige **Comparar con otro resultado cargado…**. Selecciona cualquiera de las otras cuadrículas abiertas y marca las columnas que identifican cada fila en **Mapeo de columnas**. Puedes mapear alias distintos y exportar el informe HTML.

La comparación usa las filas de la página cargada de cada cuadrícula en ese momento. Si faltan páginas o el resultado supera el límite configurado, el informe marca la cobertura parcial. Las consultas originales quedan fuera de esta ejecución. Para aplicar escrituras o guardar una receta programable, abre **Comparar tablas o consultas** con tablas reales. Las columnas que muestran solo el tamaño de un valor binario se deben excluir del mapeo.

## Comparación y sincronización desde la CLI

Guarda una receta desde **Comparar tablas o consultas**. La CLI carga los perfiles guardados. Pasa las contraseñas por `ADISDB_COMPARE_SOURCE_PASSWORD` y `ADISDB_COMPARE_TARGET_PASSWORD`. Para túneles SSH usa `ADISDB_COMPARE_SOURCE_SSH_SECRET` y `ADISDB_COMPARE_TARGET_SSH_SECRET`.

```sh
java -jar app/nexodb-studio.jar --cli compare receta.json --html diferencias.html --audit comparacion.jsonl --fail-on-difference
java -jar app/nexodb-studio.jar --cli compare receta.json --preview-sync --rows 1,3 --audit revision.jsonl
java -jar app/nexodb-studio.jar --cli compare receta.json --approve "<valor-de-approval>" --rows 1,3 --audit ejecucion.jsonl
```

La vista previa enumera las filas propuestas y devuelve `approval`. Repite la vista previa con la selección que quieras autorizar y usa sus mismos números al aplicar. Si omites `--rows`, la aprobación comprende todas las altas y actualizaciones propuestas. La comparación debe ser completa y caber en un lote de hasta 200 cambios entre tablas MySQL, MariaDB, PostgreSQL o SQL Server. Las filas exclusivas del destino se conservan. Para cargas grandes entre tablas InnoDB están disponibles las recetas paginadas de **Tareas programadas**.

Cada aprobación se comprueba contra la versión de AdisDB, la receta, las conexiones, las cuentas y roles, las definiciones de ambas tablas y los valores revisados. La CLI vuelve a comparar antes de abrir el escritor. El sincronizador comprueba las filas con bloqueo y verifica lo escrito antes de confirmar. El HTML describe la comparación previa. La bitácora JSONL usa un archivo nuevo por invocación y registra inicio, aprobación antes de escribir y resultado. Excluye las credenciales, el SQL, la clave de aprobación y los valores de las filas. La consola puede mostrar muestras de valores si la receta las habilita.

| Salida | Resultado |
|---:|---|
| 0 | Comparación completa, revisión lista, sincronización confirmada o ninguna fila que sincronizar. |
| 1 | Fallo operativo. |
| 2 | Argumentos inválidos. |
| 3 | Comparación completa con diferencias y `--fail-on-difference`. |
| 4 | Comparación parcial. |
| 5 | Revisión rechazada por cambios en la selección, las filas o el alcance, o por un destino incompatible. |
| 6 | El estado de la transacción es incierto. Vuelve a comparar antes de reintentar. |
| 7 | Fallo de auditoría. Si la consola incluye `written`, la base ya confirmó esas escrituras. Si la bitácora queda en `APPROVED`, vuelve a comparar antes de reintentar. |

## Sincronizar filas elegidas

1. Compara dos tablas de los motores compatibles. Mapea todas las columnas de la clave primaria del destino. MySQL y MariaDB requieren InnoDB. PostgreSQL requiere un esquema explícito y una tabla simple sin herencia, particiones, reglas o políticas por fila. SQL Server requiere un esquema explícito y una tabla con clave primaria habilitada, sin historial temporal ni seguridad por fila.
2. Tras una comparación completa, abre **Sincronizar filas**. Revisa la cuenta y el destino, y marca las inserciones y actualizaciones que quieres aplicar. Puedes inspeccionar hasta 200 cambios en cada revisión.
3. Confirma. AdisDB verifica los valores del origen y bloquea las filas correspondientes del destino mientras comprueba que conservan los valores revisados. Tras escribir, verifica los valores mapeados antes de confirmar la transacción. Vuelve a comparar para revisar los cambios restantes.

Si el destino es MySQL o MariaDB, puedes eliminar filas exclusivas del destino. Mapea todas sus columnas, activa **Revisar filas que solo existen en el destino** y repite la comparación. Elige las eliminaciones y confirma por separado. La sesión debe tener activas las claves foráneas. Los disparadores y las reglas de cascada del servidor siguen vigentes.

La revisión selectiva vincula la cuenta activa y la definición de cada tabla. Si cambia la definición del origen o del destino, vuelve a comparar aunque los valores sigan iguales. Para escribir, la sesión de destino debe mantener activas las comprobaciones de claves foráneas.

## Programar una sincronización

1. En la comparación de tablas guarda la receta con el origen, el destino y el mapeo de la clave primaria.
2. Abre **Herramientas avanzadas → Tareas programadas → Programar sincronización** y carga el archivo. Revisa las cuentas, la dirección y el intervalo. Autoriza las altas y actualizaciones en cada ejecución.
3. Usa **Ejecutar ahora** para ensayar la tarea y **Ver resultado** para abrir el resumen. También está disponible desde `--cli task run <id>`. Si activas el ejecutor externo, la tarea puede iniciarse con la aplicación cerrada.

Al guardar la receta, **Modo de sincronización programada** ofrece el lote revisado, la sincronización por lotes de origen a destino y la opción en ambos sentidos. El modo anterior conserva su límite de lectura de 20.000 filas y 200 cambios. Los dos modos por lotes usan la clave primaria numérica exacta de ambas tablas InnoDB. Marca hasta ocho columnas de clave en el orden de sus índices. **Filas por lado** reduce el tamaño del lote si lo fijas por debajo de 128.

Para PostgreSQL y SQL Server elige **Lote revisado**. Si el servidor rechaza la espera por un bloqueo, el programador puede repetir la revisión hasta tres intentos. En SQL Server las filas aprobadas se comprueban bajo bloqueo en la misma transacción. Un resultado de transacción incierto requiere revisión.

En ambos sentidos, primero se copian los datos del origen al destino. Si coincide la clave, prevalecen los valores de origen. Después se añaden al origen las filas que solo existen en el destino. Las tareas conservan todas las filas. El resumen registra filas recorridas, altas y actualizaciones en el destino y altas en el origen.

Cada lote confirmado permanece aplicado. Si falla un lote posterior, la tarea se pausa. Una vez revisado el destino, puedes aprobar de nuevo y repetir para copiar los cambios que falten. Cada recorrido se acota por la última clave visible al comenzar. Los cambios concurrentes en filas ya recorridas se comprueban en una ejecución posterior. La sincronización entre dos conexiones confirma sus lotes por separado.

## Comparar esquemas de MySQL y MariaDB

**Comparar esquemas** muestra diferencias de índices en hasta 200 tablas comunes. Si el servidor rechaza el catálogo de índices, muestra **Sin revisar** y conserva las diferencias de columnas. La comparación de la base completa añade hasta 500 objetos de cada tipo, incluidas vistas, disparadores, eventos, procedimientos y funciones. El detalle incluye el orden de los disparadores y la zona horaria y el estado de los eventos. Abre el detalle con doble clic o Enter.

Si una rutina modificada es compatible, el detalle ofrece **Revisar reemplazo**. El editor precarga el SQL de origen dirigido al objeto de destino y exige una confirmación al aplicar. La definición del destino debe seguir coincidiendo con la que se leyó al comparar. Revisa los permisos específicos de la rutina antes de confirmar, ya que recrearla puede requerir que se vuelvan a conceder.

[Matriz de pruebas](TEST_MATRIX.md#019185--paridad-mysql-y-mariadb)

## Revisar y seleccionar cambios de esquema

1. En **Comparación → Comparar esquemas**, elige la conexión y el esquema de origen y los del destino. Puedes limitar la comparación con **Seleccionar tablas…**.
2. Abre una diferencia con doble clic o Enter. Cuando hay dos definiciones disponibles, aparecen en paralelo junto al SQL propuesto.
3. Marca en **Incluir** las diferencias que quieres llevar al borrador. **Generar script** abre el editor asociado al destino y **Guardar como migración** guarda tu selección en un artefacto de migración.

Entre dos esquemas PostgreSQL, puedes preparar cambios de tipo integrado, valor predeterminado simple y nulabilidad para columnas ordinarias. Ejecuta el borrador del editor en una sesión dedicada sin transacciones pendientes. Si lo guardas como migración, el gestor controla la transacción y registra el resultado en el historial. Los dominios y las expresiones predeterminadas no reconocidas quedan para revisión manual. [Pruebas](TEST_MATRIX.md#019186--editor-y-comparación-estructural)
