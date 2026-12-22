# Changelog

## 0.19.223 — Exportación completa de consultas

- Exportar un SELECT o UNION ALL entre conexiones lee todas las filas mediante sesiones de solo lectura, con progreso acumulado, cancelación y reemplazo del archivo únicamente al completar. Respeta los límites escritos en el SQL y los filtros aplicados en servidor.
- Los libros Excel distribuyen los resultados de más de 1.048.575 registros en hojas consecutivas con encabezados repetidos.

## 0.19.222 — Paginación y edición entre conexiones

- Los resultados combinados navegan por todas las filas de las conexiones, permiten contar registros, saltar de página y recargar, con un máximo de 10.000 filas por página.
- Editar origen abre el registro seleccionado en su conexión real y guarda los campos físicos con clave primaria, revisión y comprobación de concurrencia. Las columnas calculadas de UNION ALL conservan su condición de solo lectura.

## 0.19.221 — Consultas entre conexiones y edición múltiple

- El editor permite combinar SELECT de conexiones abiertas con UNION ALL, mediante nombres de conexión y lecturas auxiliares aisladas. El resultado se abre en solo lectura y permite filtrar, ordenar y exportar las filas cargadas.
- Ctrl+D (también Cmd+D en macOS) selecciona las siguientes coincidencias de una palabra o texto. Escribir, pegar o borrar aplica la edición a las coincidencias seleccionadas, con Deshacer y Rehacer.

## 0.19.220 — Verificación del contenido de los respaldos

- MySQL y MariaDB muestran el total de tablas y filas en la primera página, detallan las filas por tabla e identifican las tablas vacías. La revisión del archivo resume las creaciones e inserciones y bloquea respaldos de AdisDB con tablas eliminadas sin recrear.

## 0.19.219 — Respaldos SQL

- MySQL y MariaDB incluyen DROP por defecto al exportar estructura. Se crean las tablas antes de los índices secundarios y las claves foráneas. Solo datos conserva las tablas. La exportación muestra el porcentaje y el tiempo restante estimado.

## 0.19.218 — entrega para el actualizador

- Los paquetes de escritorio incluyen el cierre del área de trabajo y conservan el modo de edición al recargar la cuadrícula mientras la autorización siga vigente.

## 0.19.217 — modo de edición al recargar

- Recargar un resultado conserva el modo de edición de la tabla seleccionada si la aprobación sigue vigente. Los cambios pendientes siguen requiriendo confirmación antes de descartarse.

## 0.19.216 — cierre del área de trabajo

- La X de la última consulta cierra el área de trabajo después de confirmar los cambios pendientes. El botón de la barra superior permite ocultar o volver a abrir el área con las pestañas que sigan abiertas.

## 0.19.215 — renombrado entre bases y firmas del editor

- SQL Server permite revisar el renombrado desde referencias con base, esquema y función. La revisión sigue los cambios explícitos de base, conserva las funciones homónimas y comprueba las dependencias de los consumidores identificados antes de retirar la función anterior.
- El editor reconoce tipos y métodos espaciales y jerárquicos de SQL Server, arreglos y funciones polimórficas de PostgreSQL y más referencias de catálogo y escritura en los dialectos compatibles.
- Las migraciones programadas vuelven a comprobar permisos e identidad del destino antes de escribir. SQLite y H2 detectan cambios en el archivo revisado. Oracle amplía la validación de permisos, cuotas y relaciones con claves únicas.

## 0.19.214 — edición revisada de Redis y control de publicación

- El explorador permite revisar y editar valores de texto UTF-8 de hasta 64 KiB en Redis 7 o posterior. El cambio preserva el vencimiento y se rechaza si cambia el destino, la cuenta o el contenido revisado.
- La validación de entrega ejecuta las pruebas gráficas con el JAR del paquete y exige un recibo por plataforma antes de publicar.

## 0.19.213 — explorador NoSQL y estabilidad del editor

- El explorador de MongoDB permite revisar y reemplazar documentos y construir agregaciones por etapas. Verifica el documento revisado antes de guardar.
- Redis incorpora búsqueda de claves por patrón, navegación por cursor, vistas previas por tipo y avisos de permisos. MongoDB y Redis permiten elegir una autoridad TLS privada por conexión.
- Cancelar una lectura o cerrar el explorador interrumpe las lecturas pendientes de MongoDB y cierra el transporte de Redis incluso durante la autenticación.
- El autocompletado del editor descarta sugerencias que usan una posición de cursor fuera del documento. El cambio corrige la excepción reproducida durante las pruebas de escritorio.

## 0.19.212 — revisión de migraciones y ensayo en staging

- Database DevOps vuelve a comprobar el esquema, la cuenta y los artefactos del destino antes de aplicar. Detecta cambios en tablas, índices, claves, vistas, rutinas, disparadores y eventos visibles para la cuenta de despliegue.
- El ensayo de GitHub Actions usa PostgreSQL desechable con TLS y un escritor restringido. Comprueba los bloqueos, la auditoría, la primera aplicación y la repetición idempotente. El workflow puede cotejar los seis recibos antes de archivarlos.
- El editor SQL mantiene la inspección en su pestaña, indica cuándo la cobertura es parcial y permite saltar a la incidencia. Una edición posterior invalida las ubicaciones calculadas.

## 0.19.211 — catálogos, exportación y transferencias

- La lectura de catálogos evita analizar SQL por cada campo de metadatos. Se verificaron catálogos de 5.000 tablas y copias de 10.002 filas en PostgreSQL, MySQL y MariaDB.
- PostgreSQL y MySQL leen las exportaciones por lotes para acotar el uso de memoria. Se verificaron paginación, exportación de 100.003 filas y cancelación en siete motores.
- MySQL y MariaDB agrupan las inserciones de transferencias reanudables. Cancelar una transferencia bloqueada conserva los lotes confirmados y permite recuperar las filas pendientes.
- SQL Server resuelve el esquema del historial de migraciones de forma consistente. El editor PostgreSQL distingue sobrecargas de funciones a partir de columnas calificadas.

## 0.19.210 — edición de celdas y ventana de resultados

- La cuadrícula conserva la posición de la fila, la celda seleccionada y el desplazamiento al guardar un cambio. También se aplica al guardado automático, incluso si se modifica la columna que ordena el resultado.
- **En ventana** abre las filas visibles del resultado en una ventana de solo lectura y conserva el orden de las filas y columnas. La consulta permanece abierta y puede seguir usándose.

## 0.19.209 — apertura y restauración de archivos SQL grandes

- Abre respaldos SQL de más de 16 MiB en una pestaña de solo lectura. Puedes avanzar, retroceder o ir a una página específica mientras AdisDB lee el archivo por bloques en segundo plano.
- Desde esa pestaña puedes enviar el mismo archivo al asistente de restauración, elegir la base de destino, revisar el respaldo y confirmar la importación.
- La apertura y la restauración admiten archivos UTF-8 y UTF-16 con BOM. La restauración muestra progreso sin saturar la interfaz con una actualización por sentencia.

## 0.19.208 — calidad de las propuestas de IA y revisión de catálogos

- El asistente adapta la sintaxis de límite de filas al motor y pide precisiones o explica permisos faltantes. El perfil de solo lectura impide cargar borradores de escritura o cambios de sesión. Vicky deja fuera del editor los bloques SQL truncados o ambiguos.
- La evaluación de IA distingue coincidencias, consultas equivalentes, aclaraciones, permisos denegados y errores de efecto en siete dialectos.
- MCP permite revisar un catálogo PostgreSQL limitado por rol y esquema. La promoción por TLS admite un certificado de confianza explícito en MariaDB.

## 0.19.207 — firmas SQL y renombrado de funciones

- En Proyecto SQL, PostgreSQL distingue sobrecargas para ir a su declaración, buscar usos y preparar el renombrado con vista previa de archivos y SQL de catálogo.
- La ayuda de firmas de Oracle distingue colecciones con nombre, incluidas VARRAY y tablas anidadas.
- SQL Server conserva la identidad de tipos definidos por el usuario cuando el argumento viene de una columna o de otra función. Respeta los permisos de lectura y mantiene sin resolver las referencias ambiguas.

## 0.19.206 — firmas SQL con tipos compuestos de PostgreSQL

- La ayuda de firmas reconoce campos de tipos compuestos, incluidos campos anidados, nombres entrecomillados y valores devueltos por funciones. Usa el tipo exacto del campo al identificar la sobrecarga.
- Distingue elementos y cortes de dominios sobre arreglos. Cuando el campo es inaccesible, se eliminó o su tipo es desconocido, la ayuda muestra las firmas disponibles sin elegir una por su cuenta.

## 0.19.205 — recuperación de transferencias y firmas de PostgreSQL

- La validación de reanudación cubre la escritura del lote, el momento anterior al COMMIT, el cierre tras confirmar y la pérdida del acuse por red. Comprueba claves compuestas, restricciones CHECK y repetición sin duplicados.
- Las transferencias a MySQL y MariaDB agrupan las búsquedas de claves cuando el tamaño y los tipos de las columnas lo permiten.
- En PostgreSQL, la ayuda de firmas distingue el tipo de un elemento del tipo de un corte de arreglo. Conserva la identidad de un dominio y mantiene la selección abierta cuando no puede determinar el tipo.

## 0.19.204 — espacio de trabajo y pruebas gráficas de macOS

- En macOS, el espacio de trabajo vuelve al monitor que ocupa, incluso si está a la izquierda o encima del principal. Si se desconecta el monitor, la ventana se ajusta al área disponible del principal.
- La confirmación de IA se ajusta al área visible y la pestaña Revisión SQL recibe más espacio en ventanas compactas al usar escala alta.
- La validación del paquete de macOS comprueba la ventana principal con el zoom predeterminado del 80 % y un espacio de trabajo guardado fuera de pantalla.

## 0.19.203 — editor SQL, recuperación y actualización

- El editor sugiere las columnas del primer SELECT al ordenar un UNION, INTERSECT o EXCEPT en PostgreSQL, SQL Server, MySQL y MariaDB. También detecta argumentos de funciones ausentes o ambiguos.
- Se verificó la reanudación de 50.002 filas y 25.001 relaciones en PostgreSQL, H2 y SQLite. MySQL avisa y registra una promoción parcial.
- La IA bloquea borradores truncados o ambiguos y mantiene visible el editor al ampliar la escala. Con clic derecho en Mensajes puedes copiar, seleccionar o limpiar la salida.
- La entrega comprueba los manifiestos y las sumas SHA-256 para Windows, Linux y macOS.

## 0.19.202 — primeros pasos y revisión de migraciones

- **Primeros pasos** incorpora un ejemplo con dos bases SQLite temporales para ver una diferencia, ensayar la migración y revisar el informe.
- La conexión guiada a MySQL y PostgreSQL permite ejecutar una primera consulta o comparar dos tablas. Puedes importar perfiles TCP básicos de DBeaver y pgAdmin en solo lectura, sin copiar contraseñas.
- **Ver informe** exporta Markdown con el SQL ensayado, las verificaciones, el SHA-256 y el comando para repetir la prueba por CLI. Un cambio en el artefacto exige repetir el ensayo antes de aprobarlo.

## 0.19.201 — mantenimiento de tablas sin corte del lote

- El borrado y vaciado por lotes continúan aunque el tiempo acumulado supere el límite general de operaciones. Cada sentencia conserva su límite de espera y **Mensajes** sigue mostrando el avance.
- Una cancelación manual se aplica al terminar la sentencia en curso. El IDE distingue una revisión agotada, una cancelación solicitada y una sentencia cuyo resultado quedó sin confirmar.

## 0.19.200 — progreso del borrado en Mensajes

- **Mensajes** indica qué tabla se está eliminando o vaciando y registra la confirmación del servidor. En motores con borrado transaccional, identifica cuándo se confirma la transacción.
- Al ejecutar `DROP DATABASE` en MySQL o MariaDB, el IDE muestra una lista previa de tablas y vistas visibles, avisa mientras espera al servidor y registra su respuesta.

## 0.19.199 — mantenimiento de tablas y administración por motor

- En MySQL y MariaDB, al borrar o vaciar las tablas de una base, el IDE revisa las claves foráneas en una sola lectura y usa una conexión auxiliar para mantener el editor disponible.
- Operaciones en segundo plano muestra el avance del mantenimiento. Si se pide cancelar durante un borrado, AdisDB espera la sentencia en curso antes de detener el lote e informa los cambios confirmados.
- SQL Server incorpora control de trabajos existentes de Agent y sincronización revisada de altas y actualizaciones. PostgreSQL incorpora gestión de membresías, políticas de lectura por fila, publicaciones y `VACUUM ANALYZE`.
- Copiar tabla muestra el SQL de creación convertido antes de aplicar el cambio. MySQL y MariaDB incorporan un informe de rendimiento por base con Performance Schema.

## 0.19.198 — actualización de escritorio

- Compara dos resultados cargados y aplica altas o actualizaciones revisadas entre MySQL y PostgreSQL.
- Las transferencias programadas entre MySQL y PostgreSQL conservan los lotes confirmados y permiten recuperar los pendientes. El programador reintenta bloqueos transitorios para sincronizaciones revisadas en PostgreSQL.
- Incluye los respaldos programados con manifiesto e informe de restauración, la conversión de UUID, JSON y enteros sin signo, y la sincronización revisada desde la CLI.

## 0.19.197 — comparación de resultados y transferencias

- Compara las filas cargadas en dos resultados sin volver a ejecutar las consultas. AdisDB indica si la cobertura es parcial y permite exportar el informe.
- La sincronización revisada admite tablas PostgreSQL y MySQL/MariaDB. Aplica las altas y actualizaciones elegidas después de validar las definiciones, la clave primaria y los valores revisados.

## 0.19.196 — conversiones y restauraciones entre motores

- La transferencia reconoce UUID, JSON y enteros MySQL sin signo. Conserva sus valores con el tipo que admite el destino y traduce valores predeterminados literales compatibles.
- Las tareas de restauración de respaldos portátiles reutilizan el importador del motor y generan el informe de ejecución. Para repetir una restauración, PostgreSQL agrupa las tablas relacionadas y SQL Server ordena las tablas hijas antes de sus padres cuando las relaciones no forman ciclos.

## 0.19.195 — restauraciones programadas verificables

- Al ejecutar una restauración programada de un respaldo de AdisDB, el programador comprueba su manifiesto de integridad antes de escribir. Si la restauración termina, deja un informe JSON con el destino, la huella del respaldo y las sentencias ejecutadas.

## 0.19.194 — comparación y sincronización por CLI

- La CLI compara tablas o consultas y puede generar un informe HTML y una bitácora JSONL. En MySQL y MariaDB permite revisar y aplicar altas y actualizaciones con una aprobación vinculada a las filas seleccionadas y a las conexiones revisadas.
- Las tareas automatizadas reciben códigos distintos para diferencias, lectura parcial, aprobación rechazada, resultado de transacción incierto y fallo de auditoría.

## 0.19.193 — actualización de escritorio

- PostgreSQL permite cambiar de base desde el Explorador, el selector de Consulta SQL o con `USE` al comienzo del bloque. AdisDB verifica la conexión de destino antes de ejecutar las sentencias siguientes.
- La ventana de comparación dedica una pestaña a cada paso, desde las fuentes hasta las diferencias. Al terminar, abre los resultados y deja visible el botón de informe, incluso con escala alta.
- Oracle incorpora administración de PDB, planes estimados y herramientas de Data Pump y depuración PL/SQL. El zoom predeterminado de macOS se mantiene en el 80 %.

## 0.19.192 — cambio de base PostgreSQL y herramientas Oracle

- El cambio de base PostgreSQL desde el Explorador, el selector de Consulta SQL y un `USE` al principio del bloque abre una sesión nueva. Se conserva la conexión activa mientras se verifica el nuevo destino.
- Oracle incluye un plan estimado con operadores y predicados del servidor, administración de PDB y exportación e importación de tablas con Data Pump.
- La ventana de comparación reserva espacio para los resultados y las acciones en tamaños compactos con escala alta.

## 0.19.191 — ayuda de firmas SQL en más motores

- El editor muestra firmas de Oracle, MySQL, MariaDB y SQL Server, incluidas funciones anidadas, tipos explícitos y argumentos opcionales cuando el catálogo los declara.
- Control + Mayús + Espacio abre la ayuda mientras se escribe la llamada. Las firmas no concluyentes se muestran como candidatas.

## 0.19.190 — escala predeterminada del 80 % en macOS

- AdisDB abre al 80 % de zoom de aplicación por defecto en macOS. Las escalas elegidas manualmente se conservan y Predeterminado vuelve al 80 %.

## 0.19.189 — interfaz más compacta en macOS

- macOS abre al 85 % de zoom de aplicación por defecto. Los menús, pestañas, iconos y el editor ocupan menos espacio y el renderizado Retina conserva su resolución.
- Idioma y apariencia permite volver a la escala predeterminada o elegir 85 % de forma explícita. Las escalas guardadas se respetan.

## 0.19.188 - conexión con MongoDB Atlas SQL

- El formulario conserva la URL JDBC de Atlas SQL al editar otros campos y genera TLS con autenticación en admin para endpoints federados.
- AdisDB libera los clientes del controlador antes de cerrar el JAR y da indicaciones concretas cuando Atlas SQL agota el tiempo de conexión.

## 0.19.187 — revisión de alcance para sincronizar filas

- La sincronización selectiva vuelve a comprobar la cuenta, el rol activo y la definición de ambas tablas MySQL o MariaDB. Un cambio de definición impide reutilizar la revisión aunque los valores de las filas sigan iguales.
- La ventana explica cuándo una comparación parcial o los metadatos faltantes dejan la sincronización fuera de alcance. Los lotes de escritura requieren que la sesión de destino compruebe las claves foráneas.
- El comparador mantiene accesibles la cuadrícula de diferencias y la acción de guardar el informe en ventanas compactas y con escala alta.

## 0.19.186 — símbolos SQL y migración selectiva

- En **Proyecto SQL**, F12 abre una definición, Mayús+F12 lista los usos y F2 presenta una vista previa de renombrado entre archivos. Se reconocen tablas, vistas, columnas calificadas y llamadas a rutinas. AdisDB vuelve a revisar el conjunto de archivos y detiene los cambios ante referencias ambiguas.
- El editor de PostgreSQL amplía la resolución de sobrecargas con funciones anidadas, expresiones numéricas, argumentos variádicos y conversiones implícitas del catálogo.
- **Comparar esquemas** muestra las definiciones en paralelo y permite excluir cambios del borrador. Entre esquemas PostgreSQL, genera cambios revisables de tipo, nulabilidad y valor predeterminado para columnas de tipos integrados.

## 0.19.185 — sincronización por lotes y revisión de definiciones

- Las tareas MySQL y MariaDB pueden sincronizar tablas por lotes en uno o ambos sentidos. En caso de conflicto gana el origen. La sincronización en ambos sentidos incorpora las filas exclusivas y conserva los datos existentes sin aplicar eliminaciones.
- Comparar esquemas muestra las definiciones de vistas, disparadores y eventos, el orden de los disparadores y la zona horaria y el estado de los eventos.
- Las rutinas compatibles con diferencias pueden pasar al editor con una revisión del destino. Si el destino cambia tras comparar, AdisDB impide el reemplazo.

## 0.19.184 — sincronización recurrente y comparación nativa de esquemas

- **Tareas programadas → Programar sincronización** permite reutilizar una receta de tablas MySQL o MariaDB. AdisDB comprueba la definición, la cuenta y las conexiones aprobadas antes de escribir. Reintenta bloqueos transitorios y pausa una ejecución cuyo resultado requiere revisión.
- La sincronización manual permite revisar filas presentes solo en el destino y eliminarlas tras una confirmación adicional. Se exige comparar todos los datos mapeados y verificar la fila completa antes de borrarla.
- **Comparar esquemas** muestra diferencias de índices nativos y redacta el SQL para añadirlos o sustituirlos. La comparación de bases completas muestra las definiciones de procedimientos y funciones que difieren.

## 0.19.183 — escala de escritorio y sincronización selectiva

- En macOS la interfaz usa la fuente del sistema y abre con un zoom inicial del 90 %. **Preferencias → Idioma y apariencia** permite guardar un zoom de 80 % a 150 %. El editor SQL acompaña el cambio y la ventana recuperada se ajusta al área útil de la pantalla.
- **Comparar tablas o consultas → Sincronizar filas** permite elegir altas y actualizaciones de un par de tablas MySQL o MariaDB. Se exige una comparación completa y la clave primaria de la tabla InnoDB de destino. AdisDB vuelve a comprobar las filas elegidas y verifica el resultado antes de confirmar la transacción.
- Las comparaciones y tareas pueden seleccionar el catálogo de una conexión MySQL abierta sin base predeterminada.

## 0.19.182 — relaciones revisadas, reconexión y comparación

- El diseñador comprueba el destino y la cuenta efectiva antes de crear o eliminar claves foráneas en PostgreSQL y SQL Server. Si una tabla o clave se recrea durante la revisión, se requiere una nueva confirmación.
- Al editar un perfil, AdisDB conserva las credenciales que no puede leer temporalmente. Reutiliza la sesión cuando el perfil sigue conectado y solicita la contraseña si necesita abrir una nueva.
- La comparación entre tablas o consultas distingue lecturas parciales por lado y exporta informes HTML sin mostrar valores. La ventana descarta los resultados anteriores si cambia el mapeo.
- **Nueva base de datos** muestra el servidor, la cuenta y el SQL antes de confirmar el nombre exacto del destino. El monitor de sesiones y las tareas programadas vuelven a comprobar el destino antes de aplicar cambios.
- Los botones del diseñador de relaciones permanecen accesibles al 200 % y el informe de comparación mantiene visibles sus acciones y resultados.

## 0.19.181 — pestañas SQL independientes

- Cada consulta aparece en la fila principal de pestañas, junto a las herramientas. El botón **+** abre una consulta o una herramienta.
- Al alternar consultas se recuperan el texto, los resultados, el límite de filas y el modo de solo lectura de cada una. Al activar una herramienta vuelven las acciones generales de la ventana.
- Cerrar una consulta conserva las demás pestañas y solicita guardar el SQL editado.

- Arrastrar archivos .sql al editor o a la fila de pestañas los abre como consultas independientes. Si un archivo ya está abierto, se vuelve a su pestaña.
- La revisión de importación de MySQL y MariaDB detecta respaldos de AdisDB que crean una tabla con un nombre y cargan los datos con otro.

## 0.19.180 — barra de consulta por motor

- La barra superior identifica el motor y muestra el contexto que corresponde a la conexión. MySQL, MariaDB y SQL Server muestran la base, Oracle y H2 muestran el esquema, y SQLite muestra el archivo.
- PostgreSQL muestra la base de la conexión activa. Para usar otra, ábrela desde el Explorador de objetos. La barra ofrece los controles de transacción según las capacidades del controlador.
- En H2, el selector y la ejecución respetan el esquema JDBC. En Oracle, el esquema seleccionado se verifica contra el servidor antes de ejecutar.
- Los botones de selección de tablas en **Buscar datos** conservan su texto al estrechar el panel con escala del 200 %.

## 0.19.179 — barra superior de consulta

- Los controles de **Consulta SQL** se muestran en la barra superior de la ventana. Se recupera una fila para el editor y **Más acciones** conserva las opciones de archivo, edición, transacción y resultados cuando la ventana es estrecha.
- Cada pestaña de consulta conserva su límite de filas y su modo de solo lectura. Las transacciones siguen ligadas a la sesión activa. **Conexiones** mantiene las acciones del explorador disponibles mientras editas.

## 0.19.178 — búsqueda de datos y revisión de migraciones

- Buscar datos muestra las tablas marcadas, permite filtrar y marcar las visibles y presenta progreso y cancelación. El resultado se abre con Enter y conserva la conexión y el catálogo elegidos.
- La búsqueda usa una conexión auxiliar de solo lectura. En PostgreSQL y SQL Server el alcance identifica el esquema y se conservan los identificadores que distinguen mayúsculas de minúsculas.
- El servidor MCP local permite revisar el motor, la huella SHA-256, el número de sentencias y el estado de aprobación de un artefacto seleccionado al iniciarlo.

## 0.19.177 — consultas y planes nativos de MongoDB

- El Explorador NoSQL obtiene bases, colecciones y documentos con el controlador oficial de MongoDB. La agregación aplica el límite en el servidor y reserva las etapas que escriben para flujos de escritura.
- **Ver plan de consulta** usa el filtro, la proyección y el orden visibles. **Medir ejecución** muestra los operadores y los conteos que informa MongoDB. La conexión tiene su propia pestaña para dejar espacio al resultado.
- Se ajustaron los permisos del Java incluido en Debian para que `dpkg` pueda copiar y cerrar sus archivos en un directorio de prueba sin elevación.

## 0.19.176 — revisión SQL del asistente y bloqueos PostgreSQL

- El asistente revisa el SQL propuesto mientras lo editas. Señala cambios de sesión, operaciones que requieren revisión e incidencias de la consulta. La configuración del proveedor ocupa una pestaña propia.
- El administrador de PostgreSQL muestra el PID en espera, el PID que bloquea, el evento y la edad de la consulta activa. Indica cuándo los permisos limitan la muestra y conserva las sesiones del servidor.
- Se ajustaron los permisos de los directorios del Java incluido para facilitar la extracción temporal en Debian.

## 0.19.175 — tareas guardadas desde la CLI e instalación en Linux

- `--cli task list` enumera las tareas y `--cli task run <id>` ejecuta una tarea guardada con sus revisiones y credenciales existentes. Las transferencias informan el total de filas insertadas, faltantes y diferentes.
- Los paquetes Debian crean las carpetas padre del Java incluido antes de instalar su contenido. La prueba de distribución usa `dpkg` sobre una carpeta temporal para detectar el problema.
- En ventanas compactas, las teclas del centro de comandos y el total de resultados ocupan renglones propios. El ensayo de PostgreSQL espera hasta poder iniciar sesión en la instancia temporal y atiende la cancelación durante su preparación.

## 0.19.174 — centro de comandos y navegación por teclado

- El centro de comandos encuentra acciones por nombre, categoría, descripción o atajo. Acepta varias palabras en cualquier orden y términos sin tildes.
- Puedes recorrer los resultados con las flechas y las teclas de página, y ejecutar con Enter mientras escribes. La ventana muestra el total y conserva visibles los atajos al reducir su tamaño.
- **Ensayar restauración** se puede abrir desde el centro de comandos.

## 0.19.173 — comparación de planes y respaldo a ensayo

- Query Store permite seleccionar dos planes históricos de una consulta. Compara los operadores, objetos, índices y filas estimadas por posición. La actividad de cada plan muestra ejecuciones, duración, CPU y lecturas lógicas del intervalo elegido.
- Al terminar un respaldo portátil de H2, SQLite o PostgreSQL, **Ensayar restauración** abre el panel con el archivo seleccionado. H2 usa una conexión auxiliar vinculada a la misma base en memoria.

## 0.19.172 — ensayo de restauración en AdisDB

- **Herramientas avanzadas → Ensayar restauración** abre un respaldo portátil de H2, SQLite o PostgreSQL con su manifiesto SHA-256. Muestra el progreso, permite cancelar y presenta el conteo esperado y restaurado, las tablas y las vistas.
- En PostgreSQL puedes elegir la carpeta de ejecutables de una instalación local. AdisDB crea una instancia temporal accesible desde este equipo. La CLI admite la misma opción con `--pg-bin`.
- Los respaldos portátiles guardados desde el diálogo SQL incluyen el manifiesto de integridad junto al archivo.

## 0.19.171 — relaciones entre bases y navegación por teclado

- El diseñador ER de MySQL y MariaDB permite editar relaciones con tablas de otra base. El selector carga los nombres de las tablas y lee las columnas al seleccionar el destino. La edición vuelve a comprobar la relación original antes de aplicar el SQL.
- El plan visual admite flechas, Inicio y Fin. La selección lleva el operador al área visible y expone sus propiedades y nombre accesible.
- Escape cancela una consulta activa aunque todavía esté pendiente una actualización del autocompletado.

## 0.19.170 — historial de rendimiento de SQL Server

- **Administración del motor → Query Store** muestra el estado de captura de la base, el espacio utilizado y las consultas con mayor duración acumulada. La tabla incluye ejecuciones, planes, duración, CPU y última ejecución en UTC.
- El panel permite leer el SQL capturado y abrir el último plan histórico en un visor de solo lectura. La sesión y la base se comprueban antes de consultar el historial.
- El visor de planes ajusta el separador a la ventana y mejora el contraste del diagrama en tema oscuro.

## 0.19.169 — revisión de solicitudes de IA y plazos independientes

- El asistente muestra el proveedor, el destino y el contenido exacto antes de enviarlo. Si cambia la conexión o la solicitud mientras se revisa, pide revisarla de nuevo.
- El SQL recibido se abre como borrador para la conexión y base de la solicitud. La auditoría local registra el proveedor y el resultado de la solicitud, sin guardar su contenido ni el token.
- Las tareas que agotan el tiempo pueden tramitar su cancelación aunque el controlador de otra conexión tarde en responder.

## 0.19.168 — operaciones en segundo plano y cancelación del editor

- **Operaciones en segundo plano** muestra las acciones, el estado y un diálogo de límites de ejecución. La selección se conserva al ordenar la tabla y al actualizar el progreso.
- Cancelar una consulta desde el editor o desde el historial mantiene la interfaz disponible y envía la solicitud a la sentencia de esa ejecución. El editor espera a que el controlador termine antes de permitir otra ejecución.
- Una cancelación lenta deja disponible el registro para otras conexiones. El reintento de la tarea cancelada se habilita al terminar su limpieza. Las operaciones que agotan el tiempo en la cola se registran con el estado correspondiente.

## 0.19.167 — esquemas de SQL Server en Database DevOps

- DevOps permite elegir el esquema de SQL Server al abrir la comparación. Cada pestaña mantiene separados los objetos homónimos, sus dependencias y las definiciones calificadas del repositorio y el espacio local.
- La verificación de una migración comprueba que la tabla o la vista exista en el esquema revisado. El empaquetado reintenta la escritura de los manifiestos si Windows bloquea temporalmente un archivo.

## 0.19.166 — esquema activo de PostgreSQL en Database DevOps

- DevOps compara las tablas y vistas del esquema activo de PostgreSQL y lo muestra junto a la base. Cambiar de esquema y pulsar **Comparar ahora** lee el catálogo correspondiente.
- La lectura auxiliar comprueba el rol activo y la verificación SQL de las tablas usa el esquema revisado. Si el esquema cambia, el diseñador pide volver a comparar.

## 0.19.165 — cancelación y actualización de catálogo en DevOps

- Cancelar una comparación mantiene la interfaz disponible y conserva el resultado anterior. La conexión auxiliar se cierra en segundo plano y el panel espera a que termine la limpieza antes de permitir otro intento.
- **Comparar ahora** vuelve a leer el catálogo de la conexión auxiliar. Cerrar la pestaña cancela su lectura sin cerrar la sesión principal.

## 0.19.164 — revisión de Database DevOps en ventanas compactas

- La lista de cambios y la comparación de tres vías conservan su espacio al aumentar el escalado. El área central se puede desplazar y ajustar con separadores. Las acciones de migración y sandbox permanecen accesibles al pie de la ventana.
- Las dos listas cargan cada comparación en una sola actualización. Si falla una lectura, el panel conserva las filas de la última comparación completada.

## 0.19.163 — firmas de funciones SQL Server

- **Firma de función** muestra el retorno, parámetros y tipos SQL Server desde el catálogo. Distingue las funciones homónimas por base y esquema y conserva la base del editor. Muestra las funciones con retorno de tabla y los alias de tipo.
- La lectura auxiliar comprueba que comparte la base y el usuario efectivo del editor antes de mostrar la firma.

## 0.19.162 — firmas de funciones PostgreSQL en el editor

- **Firma de función** distingue sobrecargas de PostgreSQL por sus tipos reales, incluidos dominios, arreglos, columnas y argumentos nombrados. Muestra el retorno y señala los parámetros opcionales y variádicos.
- La consulta al catálogo respeta la base, el rol y la ruta de esquemas del editor. La ventana conserva su ancho con listas de argumentos largas y permite copiar la firma completa.

## 0.19.161 — edición de relaciones entre esquemas de PostgreSQL

- Crea y modifica relaciones PostgreSQL desde el diagrama. El selector carga las columnas de la tabla elegida y distingue los nombres entre comillas.
- El SQL generado comprueba la base y la definición anterior. El editor conserva el destino de origen y el diálogo mantiene accesibles sus acciones al aumentar el escalado.

## 0.19.160 — edición de relaciones de SQL Server

- Modifica claves foráneas de SQL Server desde el diagrama ER, incluso si la tabla referenciada pertenece a otro esquema de la misma base. Conserva el orden de las columnas y permite elegir `SET DEFAULT`.
- Revisa la definición y el destino antes de aplicar. Si la relación cambió, contiene opciones avanzadas o el motor rechaza el reemplazo, se conserva la restricción. El SQL que se abre en el editor comprueba la base y la definición esperadas.

## 0.19.159 — esquemas de SQL Server en herramientas visuales

- Abre el diagrama desde una tabla de SQL Server o elige un esquema en el diseñador y el constructor visual. Las tablas homónimas conservan su identidad y se puede abrir la estructura referenciada de otro esquema.
- Las consultas visuales incluyen base y esquema. La creación de tablas y las acciones sobre claves foráneas usan el destino mostrado y restauran el catálogo de la sesión.

## 0.19.158 — navegación por relaciones en diagramas ER

- Abre la tabla referenciada desde el menú de una clave foránea. AdisDB añade al lienzo la tabla del mismo esquema y selecciona la columna correspondiente.
- En PostgreSQL, la espera por un bloqueo al modificar una clave foránea se limita durante la operación. El aviso indica que la relación anterior se conservó.

## 0.19.157 — edición de claves foráneas PostgreSQL

- Modifica desde el diagrama ER las columnas, el nombre y las acciones referenciales de claves foráneas estándar en el mismo esquema.
- La confirmación muestra el SQL y el destino. Si cambia la sesión o la relación, vuelve a revisar la operación. Si PostgreSQL rechaza el cambio, la clave anterior se conserva.

## 0.19.156 — exportación de diagramas en segundo plano

- Exporta el diagrama completo o la vista visible sin bloquear el diseñador. Se conservan la geometría de las tarjetas, los conectores y el tema.
- Puedes cancelar la exportación mientras se prepara el archivo. Si la escritura falla o se cancela antes de publicar, el archivo anterior se conserva.

## 0.19.155 — diagramas grandes y relaciones PostgreSQL

- La distribución automática usa el tamaño de cada tarjeta y reparte las tablas en un área más equilibrada para revisar o exportar diagramas grandes.
- PostgreSQL conserva el orden de las columnas de una clave foránea compuesta y distingue restricciones homónimas y tablas referenciadas en otros esquemas.
- Al abrir el diseñador ER o el constructor visual de consultas en PostgreSQL, se usa el esquema activo o el esquema indicado por el objeto del explorador.

## 0.19.154 — edición visual de diagramas

- La barra de acciones se distribuye en varias filas al estrechar la ventana. La flecha de exportación permite elegir JPG, PDF o un PNG del área visible con ratón o teclado.
- Las líneas de relación siguen el centro de cada columna visible. Las tarjetas actualizan tipos y valores predeterminados al recargar el catálogo.
- Mueve tarjetas con Alt y las flechas desde su lista de columnas. Deshaz o rehace los cambios de posición, tamaño y color con los botones de la barra.

## 0.19.153 — restauración de disparadores y ensayo de respaldos

- Los respaldos portátiles de SQLite incluyen disparadores de tablas y vistas. La restauración los crea después de cargar las filas históricas.
- `backup rehearse` valida el manifiesto, restaura en una base temporal H2 o SQLite y contrasta el total de filas. En SQLite también verifica las claves foráneas.

## 0.19.152 — respaldos H2 con relaciones

- Los respaldos estructurales de H2 conservan claves foráneas simples y compuestas, acciones referenciales y restricciones únicas con su tratamiento de valores nulos.
- Al restaurar tablas con dependencias entre sí, H2 procesa el reemplazo como un grupo. Si una tabla ajena al respaldo las referencia, H2 conserva el grupo y rechaza el reemplazo.

## 0.19.151 — diagramas ER extensos

- Reabre diagramas de más de mil tablas y conserva la posición, el tamaño, el color y la cuadrícula. Si el archivo tiene un error de formato, el diagrama abierto sigue visible.
- Reconstruye las tarjetas por lotes con indicador de progreso y consulta las relaciones una vez al terminar.
- Pulsa Enter o haz doble clic en una tabla de la lista para localizarla en el lienzo. Exporta el diagrama completo o guarda la zona visible como PNG.

## 0.19.150 — consultas en pantallas compactas

- La barra de consultas se distribuye en filas según el ancho disponible. Ejecutar, la selección de base y Más acciones siguen visibles.
- Cuando falta espacio en la barra de título, el menú principal ocupa su propia fila y se distribuye en más filas si hace falta.
- Los controles de paginación mantienen juntas sus etiquetas y opciones. El diagnóstico de rendimiento se puede abrir con el teclado.
- El divisor del editor reserva espacio para los resultados cuando las barras ocupan más altura por el ancho o el escalado.

## 0.19.149 — espacio de trabajo y tema del editor SQL

- El explorador y el área de trabajo tienen superficies diferenciadas, encabezados más legibles y pestañas con iconos por función.
- El menú fijo **Más acciones** permite acceder a exportación, informes y expansión de resultados cuando hay poco espacio. La barra inferior muestra la línea y columna del cursor.
- El editor SQL puede seguir el tema de la aplicación o usar un tema claro u oscuro independiente desde **Idioma y apariencia**.

## 0.19.148 — respaldos SQL desde la CLI

- Crea un respaldo con estructura y datos desde un perfil de AdisDB y un contexto seleccionado. El SQL y su manifiesto se entregan juntos en una carpeta nueva.
- Verifica el tamaño y SHA-256 de respaldos creados desde la CLI o desde las tareas programadas. La salida JSON permite detectar archivos alterados en un proceso automatizado.
- La CLI y el programador mantienen fija la conexión de lectura durante el respaldo. Si se pierde la sesión, el respaldo se detiene.

## 0.19.147 — integridad de copias y actualización verificable

- La copia de varias tablas verifica otra vez las definiciones, relaciones y el destino que se revisaron antes de escribir. Usa sesiones dedicadas y rechaza continuar si cambió el alcance.
- El laboratorio de reanudación de MySQL encuentra el controlador que AdisDB incluye con la aplicación.
- Los canales administrados pueden validar un manifiesto firmado con Ed25519, fecha de caducidad y protección contra retrocesos. El canal público conserva su configuración actual.

## 0.19.146 — acabado visual de escritorio

- Los temas claro y oscuro unifican la paleta del explorador, el editor SQL, las pestañas y la cuadrícula de resultados. Los acentos índigo señalan el foco y las acciones principales.
- El botón Ejecutar conserva su contraste en reposo y al pasar el puntero. La barra SQL permite desplazar los controles que quedan fuera del ancho de la ventana.
- La numeración resalta la línea activa y el editor mejora el contraste de la sintaxis.

## 0.19.145 — copia de varias tablas con relaciones

- Desde el Explorador, marca una o varias tablas de una base y revisa qué dependencias se incluirán antes de copiar.
- La copia crea las tablas faltantes, añade solo filas con claves primarias nuevas en las tablas existentes y conserva las relaciones equivalentes. También incorpora las claves foráneas faltantes cuando el motor puede añadirlas.
- Las copias con relaciones conservan los nombres de origen y mantienen activas las comprobaciones de integridad. El diálogo individual ofrece incluir tablas padre.

## 0.19.144 — revisión de copia y reemplazo protegido

- El diálogo de copia fija la tabla, las opciones y las sesiones al revisar. Pide escribir el destino exacto al reemplazar una tabla y rechaza cambios en el destino antes de copiar o promover la tabla provisional.
- PostgreSQL intercambia los nombres y elimina el respaldo dentro de una sola transacción. Si el destino está ocupado o cambia antes del intercambio, la tabla existente se conserva.
- La auditoría registra la aprobación, los bloqueos y los fallos que requieren recuperación. Una tabla provisional se limpia únicamente después de confirmar que la operación la creó.

## 0.19.143 — comparación reutilizable y símbolos SQL

- Compara dos tablas o dos consultas SELECT con mapeos explícitos y diferencias por fila y columna. Guarda la receta y ejecútala desde el diálogo, el programador o la CLI.
- Busca tablas y vistas en archivos SQL y en el catálogo activo. Navega al símbolo y revisa el renombrado de referencias calificadas antes de guardarlo. El editor consulta las firmas de funciones que expone el controlador.
- En las copias reanudables hacia Oracle, cada lote protege las comprobaciones de clave con un bloqueo de escritura sobre la tabla de destino. El laboratorio comprueba la pérdida abrupta del ejecutor después de un commit en MySQL y SQL Server.

## 0.19.142 — consultas agrupadas en migraciones reanudables

- PostgreSQL y H2 consultan hasta 50 claves por solicitud durante la copia reanudable y su verificación. Los lotes de escritura siguen confirmando hasta 250 filas.
- Las búsquedas agrupadas conservan la comparación por clave compuesta y la distinción entre filas coincidentes, distintas, faltantes y adicionales.
- Verificación del programador tras un cierre abrupto: conserva el progreso y solicita revisar la tarea antes de reanudarla.

## 0.19.141 — copia reanudable en más motores

- La copia por lotes de tablas relacionadas admite SQLite, SQL Server y Oracle. Conserva el orden de las relaciones y comprueba las claves al recuperar una copia interrumpida.
- SQLite exige archivos distintos y confirma la activación de las claves foráneas. En SQL Server se verifica el catálogo elegido. En Oracle, las columnas de identidad incluidas en el mapeo deben admitir valores explícitos.

## 0.19.140 — verificación de la copia por lotes

- Si al terminar una migración por lotes la verificación encuentra filas faltantes, AdisDB conserva el avance y muestra la copia como incompleta. Las tareas programadas quedan pendientes de revisión antes de volver a escribir.
- Al reanudar, se comprueban las claves del destino. Las filas modificadas o añadidas por otra conexión se conservan y aparecen en el informe.

## 0.19.139 — migraciones programadas reanudables

- Las recetas de tablas relacionadas pueden guardar el modo «Copiar por lotes y reanudar» para ejecutarlo manualmente o desde Tareas programadas.
- Ante una interrupción, la tarea conserva el registro de avance y queda pendiente de revisión antes de reanudarse. Al volver a ejecutarla, se comprueban la receta, el destino y las relaciones, y se recuperan las filas faltantes por clave primaria.

## 0.19.138 — reanudación de migraciones relacionadas

- El modo «Copiar por lotes y reanudar» confirma grupos de hasta 250 filas en tablas existentes de H2, PostgreSQL y MySQL o MariaDB con InnoDB.
- Una copia interrumpida conserva un registro por tabla. Al abrir la misma receta, AdisDB contrasta las claves con el destino para recuperar lo pendiente sin duplicar filas, incluso cuando el servidor confirmó un lote y se perdió la respuesta.
- Al terminar, la verificación muestra las filas iguales, faltantes, distintas y presentes solo en el destino. El registro persistente incluye conteos y estado, sin valores de fila ni contraseñas.

## 0.19.137 — destino de tareas SQL

- Las tareas verifican la base o el esquema en la sesión que va a ejecutar el archivo. H2 aplica el esquema elegido y PostgreSQL rechaza una base distinta de la que abrió la conexión.
- Los scripts programados usan el dialecto de la conexión. La conversión de nombres de base de MySQL y MariaDB se conserva. PostgreSQL y los demás motores conservan las referencias explícitas a sus esquemas.
- Los reportes programados consultan el destino verificado. El selector distingue los esquemas de H2 y la base principal del archivo SQLite.

## 0.19.136 — recuperación de tareas programadas

- Si un script SQL o una migración con escrituras se interrumpe, la tarea queda pausada hasta revisar el resultado en la base. El bloqueo se conserva al reiniciar AdisDB y se aplica tanto al ejecutor externo como a la ejecución manual.
- El programador conserva las revisiones y los resultados de otras tareas al guardar un cambio desde otra instancia. Los respaldos, reportes y comparaciones conservan su reintento tras el cierre.

## 0.19.135 — revisión de usuarios y objetos almacenados

- Los cambios de usuarios conservan la conexión y la base revisadas. Eliminar cuentas y modificar permisos exige escribir el destino. AdisDB rechaza acciones pendientes si cambia la conexión o transacción y respeta las sesiones de solo lectura.
- MySQL y MariaDB muestran los GRANT y REVOKE antes de aplicarlos y revisan de nuevo los permisos efectivos. La auditoría registra el resultado sin guardar las contraseñas ni el SQL.
- El Explorador exige confirmar el nombre completo al renombrar o eliminar objetos almacenados. El editor verifica que la definición sigue vigente antes de guardarla. En SQL Server, las operaciones de objetos se dirigen a la base correspondiente aunque exista un objeto homónimo en la base activa.

## 0.19.134 — copia MySQL y sesiones protegidas

- La copia entre bases MySQL y MariaDB conserva los tipos de fecha y hora, su precisión, sus valores predeterminados y la actualización automática de columnas como `updated_at`. La copia conserva la zona horaria al abrir sesiones auxiliares. Los valores predeterminados de fecha cero y los datos de esas columnas se conservan con un ajuste temporal del modo SQL.
- La cuadrícula liga el guardado a la tabla y a la sesión revisadas. Si la sesión cambia, conserva el borrador. La promoción CLI se detiene si pierde la conexión que tiene el bloqueo.
- La restauración ejecuta los bytes revisados. El editor amplía la inspección de ámbitos SQL y la descarga de controladores reintenta errores temporales.

## 0.19.133 — recuperación y validación de Oracle

- El sandbox Oracle calcula las huellas de migración y reversión en el esquema inicial del laboratorio. Los objetos visibles de otros propietarios quedan fuera de la comprobación.
- El respaldo portátil limita tablas y columnas al esquema seleccionado, incluso si su nombre contiene guiones bajos. La restauración de prueba comprueba Unicode, datos binarios, clave primaria y valores predeterminados.
- Se mejoró la validación del actualizador de Windows para comprobar la recuperación cuando falla el relanzamiento.
- La entrega de escritorio reutiliza los nombres de archivo de cada plataforma. GitHub Actions verifica los paquetes antes de publicar y sincroniza el enlace histórico.

## 0.19.132 — operaciones de base y migraciones programadas

- El menú de base permite vaciar todas las filas o eliminar todas las tablas del alcance seleccionado. AdisDB muestra las tablas antes de confirmar y comprueba sus claves foráneas.
- Tareas programadas abre recetas de migración, valida ambas conexiones y muestra las tablas antes de activar la ejecución. El programador admite comparaciones y copias incrementales recurrentes y creación de tablas una sola vez.
- El ejecutor comprueba la huella de la receta y los cambios de tablas, claves o columnas antes de escribir. Cada ejecución puede guardar un informe con los conteos por tabla.
- La publicación reemplaza los paquetes en sus nombres fijos por plataforma y arquitectura.

## 0.19.131 — tareas de migración reutilizables

- El asistente guarda y abre tareas de migración con las conexiones, las tablas relacionadas y el mapeo de columnas.
- La comparación identifica filas iguales, faltantes, distintas y presentes solo en el destino. La copia incremental agrega las filas faltantes por clave primaria dentro de una transacción.
- La restauración portátil conserva la longitud de las columnas RAW de Oracle. La matriz de laboratorio incorpora un caso de respaldo e importación en instancias Oracle aisladas.
- El actualizador de Windows usa rutas temporales más cortas para extraer el ZIP y limpiar el respaldo de la instalación anterior.

## 0.19.130 — migración de tablas relacionadas

- El menú de tablas permite revisar una migración a otra conexión. Incluye la tabla elegida y sus tablas padre, con la opción de incorporar las tablas dependientes.
- El asistente copia la estructura y todas las filas de las tablas incluidas. Comprueba las claves foráneas compuestas y circulares al completar la carga, e informa las tablas, filas y relaciones migradas.
- La copia usa conexiones independientes, muestra el avance y permite cancelar. Si ya existe una tabla con el mismo nombre en el destino, el plan se detiene antes de copiar.

## 0.19.129 — reconexión desde el explorador

- Cuando se interrumpe una sesión al leer el catálogo, el explorador identifica la conexión afectada y permite recuperarla con Actualizar o Reconectar. Las demás sesiones siguen abiertas.
- La reconexión vuelve a abrir la base PostgreSQL seleccionada mediante el perfil original y reconstruye el túnel SSH cuando está configurado.

## 0.19.128 — restauración SQL y comprobaciones en staging

- El diálogo abre la base PostgreSQL elegida y cambia a la base SQL Server seleccionada antes de transferir objetos.
- La restauración valida el archivo revisado. Los respaldos SQL preservan más estructura y datos en las rutas verificadas, incluidos valores Unicode, columnas generadas y restricciones PostgreSQL.
- La inspección consulta el catálogo para detectar columnas calificadas ausentes y comparaciones numéricas con texto. La promoción ejecuta verify.sql en el destino antes de registrar la versión.

## 0.19.127 — transferencia nativa, inspección SQL y promoción

- La copia conserva índices parciales, funcionales y con columnas incluidas entre destinos PostgreSQL. SQL Server conserva índices de filas compatibles, incluidos sus filtros y columnas incluidas.
- La copia comprueba restricciones CHECK antes de insertar filas. La transferencia de rutinas remapea referencias en SQL literal de PREPARE y señala las expresiones dinámicas que necesitan revisión.
- El menú del editor permite inspeccionar alias y CTE duplicados. La CLI puede promover artefactos aprobados a un ambiente explícito con credenciales externas y registro de ejecución.

## 0.19.126 — índices, relaciones y rutinas

- La copia de tablas conserva índices parciales y funcionales entre bases SQLite, y prefijos de índices entre MySQL y MariaDB.
- Copia claves foráneas inmediatas compatibles después de cargar los datos. El reemplazo se detiene si otras tablas referencian el destino.
- Los borradores de rutinas MySQL/MariaDB reasignan referencias estáticas de la base de origen e identifican dependencias externas para su revisión.
- El lector de scripts admite los separadores largos que AdisDB genera al exportar procedimientos y funciones.

## 0.19.125 — editor, transferencia y automatización

- El editor resuelve columnas declaradas en CTE y subconsultas derivadas y distingue el alcance del cursor en subconsultas de selección.
- Copiar una tabla conserva los índices ordinarios de columnas, incluidos los compuestos y únicos, antes de reemplazar la tabla destino.
- El Explorador prepara borradores de rutinas MySQL y MariaDB. Las funciones aritméticas con parámetros y retorno INTEGER pueden prepararse para PostgreSQL y SQL Server.
- AdisDB incorpora comandos sin interfaz gráfica para prevalidar y ensayar migraciones y un flujo de comprobación en GitHub Actions.

## 0.19.124 — laboratorios y actualizaciones

- AdisDB incluye la plantilla de los laboratorios Docker. Las ejecuciones reciben un puerto local independiente y preparan el controlador antes de iniciar el contenedor.
- El laboratorio comprueba que Docker pueda ejecutar contenedores Linux y limpia sus recursos al cancelar o fallar. Hay una prueba de migración repetible por motor.
- El actualizador verifica el tamaño y el SHA-256 de los paquetes y rechaza versiones anteriores. En macOS comprueba la versión de la aplicación antes del reemplazo.
- La compilación nativa de Linux y macOS incorpora el historial, la versión y la biblioteca SSH.

## 0.19.123 — menús de tablas y bases de datos

- El Explorador de objetos organiza las acciones de tablas y bases en menús de creación, mantenimiento, respaldo e importación.
- Las tablas tienen accesos para abrir en otra pestaña, buscar datos, administrar índices y relaciones, duplicar estructura o datos y preparar el cambio de nombre.
- MySQL y MariaDB incorporan copia a una base nueva, modificación de intercalación, importación CSV/TSV y XML, y revisión del SQL para truncar tablas o vaciar la base. Los eventos copiados quedan deshabilitados.
- El esquema se puede exportar a HTML con columnas, índices, relaciones y comentarios.

## 0.19.122 — vaciado y eliminación de tablas y colecciones

- El Explorador de objetos permite vaciar tablas conservando su estructura o eliminarlas con sus datos. La confirmación identifica la conexión y la tabla exactas.
- Las acciones están disponibles para MySQL, MariaDB, PostgreSQL, SQL Server, Oracle, SQLite, H2, Snowflake y controladores JDBC compatibles. Respetan el modo de solo lectura y las transacciones activas.
- En MongoDB nativo puedes vaciar una colección conservando sus índices o eliminar la colección y sus índices, con confirmación de servidor, base y colección.

## 0.19.121 — recuperación de conexiones y validación de migraciones

- La recuperación de contraseñas guardadas se ejecuta en segundo plano. Si falta una credencial de base o SSH, puedes ingresarla de nuevo desde el mismo perfil.
- La conexión muestra el diagnóstico de JDBC o SSH y guarda una credencial nueva solo después de conectar correctamente.
- El sandbox intenta revertir migraciones aplicadas parcialmente y bloquea la aprobación si la estructura no vuelve a su estado inicial. SQLite valida sus resultados sin leerlos dos veces.

## 0.19.120 — actualizaciones compatibles y consultas MySQL entre bases

- Los enlaces oficiales antiguos y actuales resuelven al mismo canal estable. La publicación estable también prepara el manifiesto para los clientes que usan GitHub Releases.
- Connector/J vuelve a leer los metadatos de cada resultado. Repetir un SELECT después de USE funciona con tablas del mismo nombre que tienen columnas distintas.
- El diagnóstico de SQL usa las posiciones del documento del editor con finales de línea de Windows o Unix.

## 0.19.119 — consultas entre bases y actualización multiplataforma

- Ejecuta varias instrucciones USE en un mismo script para consultar bases del mismo servidor en MySQL, MariaDB y SQL Server.
- Cada resultado conserva su base original al paginar, contar, filtrar, exportar o recargar. Un cambio de base fallido detiene el script antes de ejecutar más sentencias.
- El canal de escritorio ofrece paquetes para Windows x64, Linux x64 y ARM64, y macOS Intel y Apple Silicon, con verificación SHA-256 por plataforma.

## 0.19.118 — sandbox SQLite y consolidación profesional

- Corregido el sandbox SQLite: crea el archivo temporal antes de abrir JDBC y valida su ciclo de vida.
- El panel de revisión de tres vías incorpora un separador arrastrable y alturas mínimas para evitar contenido montado o invisible.
- `build.ps1` acepta `-BuildRoot` y `ADISDB_BUILD_DIR` para compilar fuera de rutas sincronizadas; la ruta predeterminada no cambia.
- Evidencia y bloqueos actualizados en `docs/AUDIT-0.19.118-2026-12-03.md`, las matrices y el estado de implementación.

- SQLite ya puede validar migraciones sobre un archivo temporal aislado que se elimina al terminar.
- El flujo integrado ahora cubre H2, SQLite, MySQL, MariaDB, PostgreSQL, SQL Server y Oracle; MongoDB sigue separado por no usar SQL.
- Añadida la prueba de selección del proveedor SQLite.
- Si el arranque de Docker falla después de crear recursos, el proyecto temporal se limpia automáticamente y el error original conserva el detalle de la limpieza.
- La primera ejecución prepara automáticamente el Compose y credenciales privadas del laboratorio; ya no es obligatorio copiar o editar `labs/.env` manualmente.

## 0.19.117 — sandbox real por motor

- Database DevOps ahora prepara laboratorios aislados de MySQL, MariaDB, PostgreSQL, SQL Server y Oracle mediante Docker Compose.
- Cada ejecución usa un proyecto y volumen temporales, credenciales tomadas de `labs/.env` y una conexión JDBC separada.
- El laboratorio se elimina automáticamente al terminar, incluso si la validación falla; no se reutiliza la conexión real.
- La interfaz muestra cómo preparar Docker y `labs/.env`; si falta alguna dependencia, informa el motivo concreto.
- MongoDB continúa fuera de este flujo porque los artefactos generados son migraciones SQL.
- Añadida prueba de selección de proveedores reales sin arrancar contenedores.

## 0.19.116 — políticas por ambiente para Database DevOps

- Añadidas reglas explícitas para laboratorio, staging y producción antes de promover migraciones.
- Se bloquean destinos con perfil o sesión en solo lectura y se conserva el bloqueo cuando el destino no está abierto.
- Producción exige aprobación de sandbox para cada migración pendiente y confirmación escrita `PRODUCCION`.
- Un ambiente ya vinculado no puede cambiar de conexión accidentalmente; primero debe desvincularse de forma explícita.
- Añadida prueba de contrato para las compuertas de seguridad y documentación del nuevo corte.

## 0.19.115 — perfiles persistentes por ambiente

- La promoción DevOps guarda únicamente el identificador del perfil elegido para `laboratorio`, `staging` o `produccion`; nunca guarda contraseñas ni secretos.
- Si un ambiente ya tiene un perfil vinculado y ese perfil no está abierto, la aplicación bloquea el despliegue hasta que se conecte la sesión correcta.
- La revisión final indica si el perfil del ambiente fue verificado, si falta abrirlo o si se vinculará por primera vez.

## 0.19.114 — destinos independientes y verificación del paquete

- La revisión final de migraciones muestra las conexiones abiertas como destinos independientes y permite seleccionar la conexión real donde se aplicará el plan.
- Antes de ejecutar, el plan se vuelve a leer contra el destino elegido; si el destino está cerrado, cambió de motor, no tiene pendientes o queda bloqueado por aprobación, la ejecución se detiene sin modificar la base.
- La auditoría registra la conexión destino efectiva y el ambiente seleccionado, sin guardar SQL, datos ni credenciales.
- El verificador de entregas acepta el manifiesto STABLE versionado que genera el actualizador, comprueba el SHA-256 del ZIP y valida el marcador interno de versión; ya no rechaza paquetes válidos por esperar un manifiesto multiplataforma distinto.

## 0.19.113 — aprobación consumida antes del despliegue

- Los artefactos generados por Database DevOps quedan marcados como protegidos y requieren `approval.json` antes de ejecutar una migración.
- El servicio lee y verifica la aprobación, el hash exacto de `up.sql`, `down.sql`, `verify.sql` y `metadata.json`, además del motor de destino.
- Si falta la aprobación, el artefacto fue modificado o el motor no coincide, el plan queda bloqueado con un mensaje explicativo; las migraciones heredadas siguen funcionando.
- El panel de migraciones muestra cuántos elementos están bloqueados y explica cómo corregir una aprobación faltante o inválida.
- Antes de aplicar, se abre una revisión final con destino, motor, migraciones y aprobaciones verificadas; el despliegue requiere una acción explícita.
- Los intentos de despliegue se registran en la auditoría local sin almacenar SQL, datos o credenciales.
- La revisión final incorpora la selección explícita de ambiente (`laboratorio`, `staging` o `produccion`) y registra la decisión.

## 0.19.112 — aprobación verificable de migraciones

- El sandbox muestra **Aprobar resultado** solamente después de una ejecución exitosa.
- Se genera `approval.json` con una huella criptográfica del artefacto y de la evidencia del entorno aislado.
- La aprobación deja de coincidir si cambia cualquier archivo de la migración o el contexto verificado.

## 0.19.111 — prevalidación del artefacto sandbox

- El diálogo del sandbox solo habilita la ejecución cuando encuentra `up.sql` y `verify.sql`.
- La interfaz informa si existe `down.sql` y diferencia limpieza compensatoria de limpieza manual.

## 0.19.110 — resultado del sandbox visible en DevOps

- Database DevOps recibe el resultado de la validación del sandbox y lo muestra en el estado del panel.
- La interfaz conserva la revisión explícita de evidencia y no convierte una validación fallida en permiso de aplicación.

## 0.19.109 — progreso visible en Database DevOps

- La comparación de Database DevOps muestra avance por fases y porcentaje mientras lee el catálogo, el repositorio y los objetos.
- Se mantiene la cancelación, el límite de tiempo y la conservación de la última comparación válida.
- La interfaz informa qué etapa está ejecutando para distinguir una lectura lenta de un bloqueo real.

## 0.19.108 — comparación DevOps con límite y cancelación segura

- La lectura de catálogo y repositorio de Database DevOps queda registrada como operación en segundo plano.
- Se respeta el límite de tiempo configurado y se puede cancelar la lectura sin perder los resultados anteriores.
- Si un controlador JDBC deja de responder, la interfaz informa que se agotó el tiempo en lugar de aparentar un bloqueo.
- Las actualizaciones de Swing se ejecutan en el hilo correcto, incluso cuando el tiempo máximo cancela automáticamente la operación.
- Una conexión auxiliar ocupada ya no hace que DevOps reutilice la conexión principal; la lectura falla de forma segura y se puede reintentar.
- Las operaciones en cola también respetan el tiempo máximo; ya no pueden quedar esperando un turno indefinidamente.

## 0.19.107 — reemplazo seguro mediante staging

- El reemplazo de tablas existentes prepara estructura y datos en una tabla temporal antes de intercambiarla.
- MySQL, MariaDB, PostgreSQL, Oracle, SQLite y H2 usan renombrado controlado; los motores sin intercambio seguro rechazan la operación sin borrar el destino.
- Si falla la promoción, se intenta restaurar el nombre original y se limpia el staging restante.
- Se añadió una prueba de integración H2 que verifica que las filas antiguas no sobreviven y que el reemplazo queda protegido.

## 0.19.106 — copia segura de defaults por columna

- La copia de tablas identifica la columna exacta cuando MySQL u otro motor rechaza un `DEFAULT`, incluyendo casos como `updated_at`.
- El reintento omite únicamente el default rechazado y conserva los demás defaults portables; solo usa un modo sin defaults como último recurso cuando el controlador no informa la columna.
- El mensaje de compatibilidad conserva el error original y explica qué decisión se tomó, sin modificar la tabla de origen.
- Se añadieron regresiones para los formatos habituales de error de defaults y la extracción de la columna afectada.

## 0.19.105 — copia tolerante y alineación numérica

- La copia de tablas reintenta la creación sin defaults cuando el motor de destino rechaza una definición heredada, evitando errores como `Invalid default value for 'created_at'`.
- El resultado de la copia informa qué defaults se omitieron y conserva la tabla de origen intacta.
- Las columnas `DECIMAL`, `NUMERIC`, `DOUBLE`, `FLOAT`, `REAL`, `BIGINT`, `INT`, `SMALLINT` y `TINYINT` se alinean a la derecha en las cuadrículas de resultados.
- Se añadieron regresiones para el fallback de DDL y la alineación numérica.

## 0.19.104 — copia de tablas multimotor y defaults portables

- La copia de tablas adapta tipos JDBC a MySQL/MariaDB, PostgreSQL, SQL Server, Oracle, SQLite y H2 en lugar de reutilizar literalmente el tipo del motor de origen.
- Los valores predeterminados no portables (fechas cero, `ON UPDATE`, `nextval(...)` y casts PostgreSQL) se omiten de forma segura y se muestran como advertencias al terminar la copia.
- `CURRENT_TIMESTAMP` se traduce según el tipo de columna y el motor de destino (`CURRENT_DATE`, `SYSDATETIME()` o `CURRENT_TIMESTAMP`).
- La operación conserva copia por lotes, reanudación por clave primaria, reemplazo opcional y verificación posterior sin modificar el origen.
- Se añadió `TableCopyDialectTest` para comprobar tipos binarios, longitudes y defaults incompatibles.

## 0.19.103 — sandbox visible y protección de destinos

- Database DevOps incorpora **Validar sandbox** junto al diseño de migraciones; la carpeta del artefacto se puede elegir y la ejecución queda bloqueada hasta inyectar un proveedor de destino aislado real.
- Las sesiones H2 ya aprovisionan automáticamente un destino en memoria aislado desde esa pantalla; los demás motores conservan el bloqueo hasta conectar su proveedor de laboratorio real.
- El servicio rechaza explícitamente entornos `production`, `prod` y `produccion`, además de exigir la marca de aislamiento existente.
- La marca de aislamiento ya no es suficiente: el proveedor debe entregar evidencia de red, credenciales, destino y ejecución; cada aserción de `verify.sql` queda registrada por separado.
- La evidencia de sandbox redacta contraseñas, tokens y credenciales incrustadas en URLs JDBC.
- `SafeTabbedPane` y las pestañas de consulta en modo envolvente eliminan la carrera de `BasicTabbedPaneUI` durante cambios de tema y recuperación del espacio de trabajo.
- Pruebas dirigidas de sandbox H2 y apariencia pasan; la batería completa de 0.19.102 también pasó antes de estas mejoras.

## 0.19.102 — sandbox aislado para migraciones

- `MigrationSandboxService` ejecuta artefactos con `up.sql`, `verify.sql` y `down.sql` opcional únicamente contra una conexión declarada como aislada.
- Los artefactos generan comprobaciones de existencia de tablas según el motor; `verify.sql` debe devolver filas de evidencia para aprobarse.
- La ejecución publica progreso y admite cancelación cooperativa; la evidencia conserva motor, producto, versión, controlador, huellas estructurales, sentencias y errores.
- Si existe `down.sql`, se intenta una limpieza compensatoria incluso cuando la verificación falla. No se presenta como rollback transaccional universal.
- `MigrationSandboxServiceTest` prueba el flujo completo con un H2 en memoria real y comprueba el rechazo de destinos no aislados.
- La cobertura por MySQL/MariaDB, PostgreSQL, SQL Server y Oracle queda explícitamente pendiente de laboratorios reales.

## 0.19.101 — particiones nativas en el catálogo profesional

- MySQL y MariaDB enumeran particiones de tablas desde `INFORMATION_SCHEMA.PARTITIONS`, omitiendo la fila resumen de tablas no particionadas.
- PostgreSQL enumera la relación padre/hijo de particiones declarativas mediante `pg_inherits`, `pg_class` y `pg_namespace`, excluyendo namespaces del sistema en lecturas amplias.
- Oracle enumera particiones visibles mediante `ALL_TAB_PARTITIONS`, respetando el propietario y el límite de permisos del usuario.
- La matriz de capacidades y la prueba de contrato distinguen esta cobertura parcial de las subparticiones y de la verificación en servidores reales.

## 0.19.100 — DevOps en segundo plano y revisión de tres vías visible

- Database DevOps lee el catálogo mediante una conexión auxiliar de solo lectura; la conexión principal queda disponible para abrir otra base o iniciar otra operación.
- La cancelación de la comparación interrumpe la sesión auxiliar que realmente está leyendo el catálogo y conserva los resultados anteriores hasta completar una nueva lectura.
- La tabla de cambios de tres vías conserva una altura mínima y filas legibles, incluso cuando la comparación tiene pocos objetos o la ventana se redimensiona.
- Se añadieron regresiones de interfaz para verificar que el selector, la tabla de tres vías y las fuentes base/repositorio/local sigan visibles.

## 0.19.99 — catálogo nativo y DevOps estable

- Los adaptadores JDBC enumeran esquemas mediante `DatabaseMetaData.getSchemas()` y conservan un orden determinista para MySQL/MariaDB, PostgreSQL, Oracle y SQL Server.
- MySQL/MariaDB incorporan al catálogo normalizado rutinas, triggers y eventos; SQLite recupera triggers de usuario desde `sqlite_master` sin presentar objetos internos.
- Database DevOps separa los mensajes, la selección y las acciones de la tabla para que la comparación y la revisión de tres vías no se superpongan al redimensionar la ventana.
- La compilación incluye pruebas de contrato para los catálogos nativos y una prueba de interfaz que verifica que los estados inferiores permanezcan separados.

## 0.19.98 — campana con contador superpuesto

- La campana de notificaciones conserva únicamente el icono cuando no hay novedades.
- Cuando existe una actualización, el contador aparece como una insignia circular sobre la esquina de la campana, sin desplazar el texto ni ocupar espacio adicional en la barra de estado.
- Los contadores de más de 99 avisos se resumen como `99+` y mantienen contraste en los temas claro y oscuro.
- El comportamiento de apertura del panel, sus acciones y el anclaje inferior derecho se conserva sin bloquear el espacio de trabajo.

## 0.19.97 — panel de notificaciones con acciones siempre accesibles

- El centro de notificaciones se expande desde la esquina inferior derecha sin quedar recortado por la barra de estado o la barra de tareas.
- Las novedades largas se muestran dentro de un área desplazable y conservan visibles **Ver detalles** y **Actualizar ahora**.
- El panel respeta el área útil del monitor, mantiene el estilo claro/oscuro y evita que el texto de una actualización empuje sus acciones fuera de la ventana.
- La ventana conserva el comportamiento no modal del centro de notificaciones y permite revisar la actualización sin bloquear el espacio de trabajo.

## 0.19.96 — catálogo nativo multimotor por todos los esquemas visibles

- PostgreSQL y Oracle ya consultan sus catálogos nativos en todos los esquemas que el usuario puede ver, en lugar de limitarse al esquema actual de la sesión.
- El snapshot normalizado conserva los objetos nativos de cada esquema para funciones, procedimientos, triggers, secuencias, tipos, dominios, vistas materializadas, packages, sinónimos y jobs cuando el motor los expone.
- La lectura mantiene la frontera de permisos del servidor: PostgreSQL excluye namespaces del sistema y Oracle usa las vistas `ALL_*`, sin ejecutar escrituras ni elevar privilegios.
- `MetadataCatalogNativeObjectsTest` verifica que una lectura PostgreSQL preserve objetos provenientes de más de un esquema y que no añada un filtro accidental por esquema.

## 0.19.95 — cambio explícito de base PostgreSQL por SSH

- Las bases PostgreSQL descubiertas en **Bases de datos** ya no se tratan como si fueran esquemas de la conexión actual.
- **Usar esta base** abre una sesión nueva desde el perfil persistido, reconstruye el túnel SSH cuando corresponde y reemplaza la sesión anterior solo después de conectar correctamente.
- Al seleccionar o expandir otra base se informa que requiere activación; se evita mezclar objetos, resultados o metadatos de la base anterior.
- El explorador se refresca después del cambio y conserva el catálogo de la nueva sesión.

## 0.19.94 — PostgreSQL por SSH y cobertura explícita

- PostgreSQL ya lista las bases disponibles desde la carpeta **Bases de datos**, incluyendo conexiones abiertas mediante túnel SSH; se usa `pg_catalog.pg_database` en lugar de `DatabaseMetaData.getSchemas()`, que devuelve esquemas y no bases.
- Database DevOps ya marca `No verificado` cuando las columnas coinciden pero las claves e índices no fueron inspeccionados, y muestra el estado de cobertura en la barra inferior.
- `MetadataCatalog.Snapshot` expone cobertura estructurada por área y estados seguros de objetos.
- Añadida `MetadataCatalogCoverageTest` al recorrido de pruebas.

## 0.19.93 — paridad de catálogo SQLite

- `MetadataCatalog.Snapshot` expone cobertura estructurada por área y clasificación segura de objetos presentes, inexistentes, no soportados, sin permisos o no inspeccionados.
- Se añadió `MetadataCatalogCoverageTest` y se incorporó al recorrido de pruebas para evitar falsos “sin diferencias” cuando el catálogo está incompleto.

## 0.19.93 — paridad de catálogo SQLite

- El catálogo normalizado conserva si una columna es generada u oculta, sin perder esa diferencia durante comparaciones DevOps.
- SQLite usa `PRAGMA table_xinfo` para leer columnas ordinarias, generadas y ocultas; no se presenta una columna generada como idéntica a una definición incompleta del repositorio.
- Añadida `SQLiteMetadataReaderTest`, ejecutable con el controlador SQLite de laboratorio, y documentada la limitación de verificación por versión del controlador.
- Añadida la fachada `DatabaseAdapter`/`DatabaseAdapters`; Database DevOps la usa para consumir el catálogo cacheado sin duplicar lógica JDBC.
- Añadida `DatabaseAdapterTest` para comprobar identidad, capacidades teóricas y delegación del catálogo sin simular un motor.
- GitHub CLI reconoce la respuesta localizada de WinGet cuando el paquete ya está instalado y busca `gh.exe` también en los paquetes administrados por WinGet.

## 0.19.92 — siguiente entrega P0.1

- Añadido `MetadataCatalog.ReadMode` con políticas `FAST`, `ADAPTIVE`, `FULL`, `INCREMENTAL`, `ON_DEMAND` y `SNAPSHOT`.
- Añadido `ReadOptions.full()`: una comparación completa ya no omite relaciones e índices al superar 200 tablas.
- Separadas las capacidades observadas de la matriz teórica del motor; una función no se anuncia como inspeccionada sin evidencia del catálogo.
- Añadida `MetadataCatalogFullModeTest` con 201 tablas sintéticas y comprobación de recorrido completo.
- Añadidas matrices de pruebas y paridad profesional con estados de implementación y verificación separados.
- Documentada la arquitectura real del núcleo y sus límites actuales.

## 0.19.91

- Iconografía vectorial consistente en resultados, paginación, búsqueda, selección de archivos y Database DevOps.
- Explorador de objetos con ancho inicial compacto y separador redimensionable.
- Reporte de estado 0.19.91 y manifiesto de paquete reproducible.
