# Data Compare — estado

Database DevOps compara estructura entre base, repositorio y espacio local, con revisión de tres vías y selección explícita de cambios.

**Comparar tablas o consultas** permite reutilizar el mapeo y guardar un informe. Los resultados pueden proceder de tablas o consultas SELECT. Cuando un lado supera el límite, el informe distingue las ausencias comprobadas de las que quedan sin determinar.

## Sincronizar filas elegidas

1. Compara dos tablas MySQL o MariaDB. Mapea todas las columnas de la clave primaria del destino y marca esas columnas como clave. La tabla destino debe usar InnoDB.
2. Tras una comparación completa, abre **Sincronizar filas**. Revisa la cuenta y el destino, y marca las inserciones y actualizaciones que quieres aplicar. Puedes inspeccionar hasta 200 cambios en cada revisión.
3. Confirma. AdisDB verifica los valores del origen y bloquea las filas correspondientes del destino mientras comprueba que conservan los valores revisados. Tras escribir, verifica los valores mapeados antes de confirmar la transacción. Vuelve a comparar para revisar los cambios restantes.

Para eliminar filas presentes solo en el destino, mapea todas las columnas del destino, activa **Revisar filas que solo existen en el destino** y repite la comparación. Elige las eliminaciones y confirma por separado. La sesión debe tener activas las claves foráneas. Los disparadores y las reglas de cascada del servidor siguen vigentes.

## Programar una sincronización

1. En la comparación de tablas guarda la receta con el origen, el destino y el mapeo de la clave primaria.
2. Abre **Herramientas avanzadas → Tareas programadas → Programar sincronización** y carga el archivo. Revisa las cuentas, la dirección y el intervalo. Autoriza las altas y actualizaciones en cada ejecución.
3. Usa **Ejecutar ahora** para ensayar la tarea y **Ver resultado** para abrir el resumen. También está disponible desde `--cli task run <id>`. Si activas el ejecutor externo, la tarea puede iniciarse con la aplicación cerrada.

Cada ejecución conserva las filas que solo existen en el destino. Revisa hasta 20.000 filas por tabla y admite hasta 200 cambios por lote. Un bloqueo transitorio admite hasta tres intentos. Una ejecución interrumpida tras iniciar una escritura requiere revisión antes de poder ejecutarse otra vez. Si cambias la receta, la cuenta o la definición de una tabla, vuelve a revisar y aprobar la tarea.

## Comparar esquemas de MySQL y MariaDB

**Comparar esquemas** muestra diferencias de índices de hasta 200 tablas comunes. Si una tabla queda con índices **Sin revisar**, la comparación de columnas sigue disponible. La comparación de una base completa también muestra hasta 100 procedimientos y 100 funciones por lado. Usa doble clic o Enter para leer el detalle. El borrador genera DDL para índices secundarios compatibles y ciertas rutinas nuevas con `SQL SECURITY INVOKER`. Los índices adicionales, las claves primarias y las rutinas existentes requieren una revisión a partir del DDL mostrado.

[Matriz de pruebas](TEST_MATRIX.md#019184--sincronización-recurrente-y-comparación-de-esquemas)
