# Informe de estado de AdisDB 0.19.41

## Reinicio y cierre en macOS

- El cambio de tema conserva la preferencia y relanza la aplicación usando el paquete `.app` real mediante `open -n`, incluso cuando el lanzador no expone la ruta de jpackage.
- El cierre normal termina explícitamente el proceso después de cerrar sesiones, tareas y ventanas; esto evita que el proceso Java quede vivo aunque la ventana ya no sea visible.
- Si existen cambios pendientes, la operación se detiene de forma segura y no pierde el trabajo.

## Diseñador visual de tablas

- La cuadrícula de columnas incorpora edición directa del valor predeterminado SQL, con expresiones frecuentes por motor (por ejemplo `CURRENT_TIMESTAMP`, `GETDATE()` o `SYSDATE`) y entrada libre para funciones y literales propios.
- Se añadió una guía visible para distinguir un valor SQL de texto literal y se reforzaron los encabezados, el ancho de columnas, la selección y el área de edición para una lectura más cercana a SQLyog.
- El diseñador de tabla nueva conserva las opciones de clave primaria, NULL, identidad/autoincremento, índices, comentarios, columnas generadas, expresiones, charset, collation y valores ENUM/SET; las opciones exclusivas de MySQL/MariaDB permanecen deshabilitadas en SQL Server y otros motores.
- La vista previa sigue siendo la fuente de confirmación: el SQL generado se valida antes de crear o modificar la tabla y no se ejecutan cambios hasta confirmar.

## Ejecución por lotes de SQL Server

- El editor reconoce `GO` y `GO n` únicamente cuando la conexión es SQL Server, sin partir palabras como `GOOSE` ni afectar `DELIMITER` de MySQL/MariaDB.

## Mejora visual de paneles

- Los divisores entre explorador, editor, resultados, Git y paneles auxiliares usan ahora un tratamiento común de cuatro píxeles de agarre, fondo discreto y bordes de bajo contraste.
- El explorador ya no suma un borde adicional al separador principal, por lo que queda visualmente alineado con la división del área Git.
- Se conserva el cursor de redimensionamiento y el diseño continuo, por lo que los paneles siguen siendo ampliables y reducibles con el mouse.
- El estilo se aplica desde `UiDesign` y `ThemeManager` a todos los `JSplitPane` del marco y las pestañas; los diálogos reciben además el tamaño y colores globales del tema.
- El explorador principal dejó de usar una línea intensa; el borde se adapta al tema claro u oscuro.

La matriz completa solicitada en el documento de requisitos está en [DATABASE_ENGINE_CAPABILITIES.md](DATABASE_ENGINE_CAPABILITIES.md). Sus estados distinguen implementación comprobable de soporte parcial, no verificado o no nativo.

## Entregado en esta versión

- SQL Server ahora permite crear y editar procedimientos almacenados, funciones escalares, vistas y triggers desde el explorador.
- Las plantillas nuevas usan T‑SQL real: parámetros `@`, `SET NOCOUNT ON`, bloques `BEGIN/END`, funciones `RETURNS` y triggers sobre tablas.
- La edición existente usa `CREATE OR ALTER`, evitando borrar rutinas antes de aplicar cambios.
- Las definiciones se leen con `OBJECT_DEFINITION`, se conservan por esquema y se exportan con `GO`.
- El menú contextual incluye crear, modificar, eliminar, renombrar, exportar, guardar en Git y preparar ejecución.
- Los procedimientos SQL Server generan `EXEC [esquema].[procedimiento]`; las funciones generan `SELECT [esquema].[funcion](...)`.
- El explorador carga funciones SQL Server desde `sys.objects`, triggers desde `sys.triggers` y notificaciones desde `sys.event_notifications`.
- La carpeta de eventos ofrece un script guiado para `CREATE EVENT NOTIFICATION` y Service Broker, ya que SQL Server no implementa eventos como MySQL.
- Se mantiene la compatibilidad anterior de MySQL/MariaDB con `DELIMITER`, SQL mode y validación de reemplazo.

## Referencias de comportamiento

La implementación sigue la forma documentada por Microsoft para [`CREATE PROCEDURE`](https://learn.microsoft.com/en-us/sql/t-sql/statements/create-procedure-transact-sql), [`CREATE FUNCTION`](https://learn.microsoft.com/en-us/sql/t-sql/statements/create-function-transact-sql), [`CREATE TRIGGER`](https://learn.microsoft.com/en-us/sql/t-sql/statements/create-trigger-transact-sql) y [eventos DDL](https://learn.microsoft.com/en-us/sql/relational-databases/triggers/ddl-events). Los permisos siguen siendo los del servidor: normalmente se requiere `CREATE` y `ALTER` en el esquema y `VIEW DEFINITION` para leer el código.

## Pendiente para una paridad completa

1. Diseñadores visuales de parámetros, columnas, índices, permisos, dependencias y opciones avanzadas de cada rutina.
2. Procedimientos compilados de forma nativa, `WITH RECOMPILE`, `EXECUTE AS`, funciones CLR y todos los tipos de funciones table-valued.
3. Administración de SQL Server Agent, Extended Events, Service Broker, backups, Always On, replicación y planes gráficos.
4. Generación y ejecución asistida de notificaciones de eventos con selección de servicio, ámbito y grupos DDL válidos.
5. Equivalentes nativos para PostgreSQL, MySQL/MariaDB y SQLite: roles, extensiones, eventos, jobs, pragmas, WAL, replicación y diagnóstico.
6. Pruebas de integración automatizadas contra instancias reales y matrices de permisos por versión/edición.

La entrega mantiene una experiencia unificada, pero cada motor debe seguir exponiendo únicamente las opciones que realmente soporta y explicar los permisos necesarios antes de ejecutar cambios.
