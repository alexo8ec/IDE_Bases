# Informe de estado de AdisDB 0.19.74

**Corte documentado:** 1 de diciembre de 2026  
**Estado:** compilado y publicado para Windows  
**Paquete:** [AdisDB-win64.zip](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/AdisDB-win64.zip)  
**Manifiesto:** [dist/update-manifest.json](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/update-manifest.json)

Este informe reemplaza al reporte 0.19.73. Describe capacidades con código identificable y separa lo verificado de lo que todavía necesita pruebas contra servidores reales.

## Avance comprobable por fase

| Fase | Estado en 0.19.74 | Qué existe hoy | Qué falta para cerrarla |
|---|---|---|---|
| Núcleo y catálogo | Iniciada | Catálogo normalizado, snapshots inmutables, huella SHA-256, lectura adaptativa, caché y cancelación por interrupción | Versiones, ediciones y permisos efectivos; dependencias de vistas, funciones y procedimientos |
| Adaptadores PostgreSQL | Iniciada | Selección de base, objetos nativos y rutinas desde `pg_proc` con argumentos de identidad | RLS, publicaciones, mantenimiento y matriz real de versiones/permisos |
| Adaptadores Oracle | Iniciada | Categorías nativas y rutinas desde `ALL_PROCEDURES`; miembros de packages se clasifican con `ALL_ARGUMENTS`, conservando propietario, subprograma y sobrecarga | PDB, Data Pump, DBMS_XPLAN y pruebas reales |
| Adaptador MongoDB | Iniciada | Explorador nativo por reflexión con bases, colecciones y documentos JSON | Integrarlo al árbol de conexiones, CRUD, agregaciones, Explain y pruebas reales |
| Base ↔ repositorio | Iniciada | Comparación de tablas, columnas, claves e índices; paquetes de migración revisables | Normalización completa por dialecto y pruebas con proyectos reales |
| Comparación de tres vías | Iniciada | Base, `HEAD`, espacio local, selección de origen y SQL revisable | Despliegue controlado de la resolución |
| Diagramas ER | Iniciada | Layout por alturas reales y verificación de 901 tarjetas sin intersecciones | Auto-organización y navegación para más de 500 tablas |

## Mejoras entregadas en esta versión

- `SchemaObjectLister` añade un adaptador Oracle nativo para funciones y procedimientos usando `ALL_PROCEDURES` y `ALL_ARGUMENTS`.
- Se conserva el propietario y se compone `paquete.subprograma` cuando Oracle expone un miembro de paquete.
- El número de sobrecarga queda en el detalle del objeto para diferenciar rutinas con el mismo nombre.
- `MainFrame` usa el adaptador Oracle antes de la ruta JDBC genérica.
- Se añadió `OracleRoutineAdapterTest` para verificar la consulta de funciones, procedimientos, propietario y sobrecarga.

## Verificación realizada

- `build.ps1`: compilación completa correcta.
- Compilación dirigida de `OracleRoutineAdapterTest`: correcta.
- La ejecución de Java en este entorno no finaliza de forma estable incluso para pruebas estáticas; por eso no se declara una ejecución runtime aprobada.
- La validación contra Oracle real, packages, versiones y permisos todavía está pendiente.

## Pendientes prioritarios

1. Ejecutar pruebas Oracle reales por versión, packages y permisos.
2. Completar el adaptador específico de MongoDB e integrarlo al explorador de conexiones.
3. Completar RLS, publicaciones y mantenimiento de PostgreSQL.
4. Integrar la resolución de tres vías con despliegues controlados por ambiente.
5. Añadir paginación/virtualización y recuperación para catálogos muy grandes y diagramas de más de 500 tablas.
6. Completar administración avanzada de SQL Server, CI/CD controlado y pruebas de concurrencia/cancelación/recuperación.

Estos pendientes también están reflejados en [ADISDB_PLATFORM_ROADMAP.md](../ADISDB_PLATFORM_ROADMAP.md) y en la [matriz de capacidades](DATABASE_ENGINE_CAPABILITIES.md).
