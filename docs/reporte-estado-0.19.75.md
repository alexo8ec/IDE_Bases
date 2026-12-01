# Informe de estado de AdisDB 0.19.75

**Corte documentado:** 1 de diciembre de 2026  
**Estado:** compilado y publicado para Windows  
**Paquete:** [AdisDB-win64.zip](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/AdisDB-win64.zip)  
**Manifiesto:** [dist/update-manifest.json](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/update-manifest.json)

Este informe reemplaza al reporte 0.19.74. Describe capacidades con código identificable y separa lo verificado de lo que todavía necesita pruebas contra servidores reales.

## Avance comprobable por fase

| Fase | Estado en 0.19.75 | Qué existe hoy | Qué falta para cerrarla |
|---|---|---|---|
| Núcleo y catálogo | Iniciada | Catálogo normalizado, snapshots inmutables, huella SHA-256, lectura adaptativa, caché y cancelación por interrupción | Versiones, ediciones y permisos efectivos; dependencias de objetos programables |
| Adaptadores PostgreSQL | Iniciada | Objetos nativos y rutinas desde `pg_proc` con argumentos de identidad | RLS, publicaciones, mantenimiento y matriz real de versiones/permisos |
| Adaptadores Oracle | Iniciada | Rutinas top-level y miembros de packages desde `ALL_PROCEDURES`/`ALL_ARGUMENTS`, con propietario y sobrecarga | PDB, Data Pump, DBMS_XPLAN y pruebas reales |
| Adaptador MongoDB | Iniciada | Explorador nativo por reflexión, URI centralizada, límites acotados, snapshot de bases/colecciones y cancelación cooperativa | Integrarlo al árbol de conexiones, CRUD, agregaciones, Explain y pruebas reales |
| Base ↔ repositorio | Iniciada | Comparación estructural y paquetes de migración revisables | Normalización completa por dialecto y proyectos reales |
| Comparación de tres vías | Iniciada | Base, `HEAD`, espacio local y selección de origen | Despliegue controlado de la resolución |
| Diagramas ER | Iniciada | Layout por alturas reales y verificación de 901 tarjetas sin intersecciones | Auto-organización y navegación para más de 500 tablas |

## Mejoras entregadas en esta versión

- `MongoNativeClient` valida la URI y carga únicamente JAR disponibles de la carpeta indicada.
- Las lecturas de bases, colecciones y documentos tienen límites seguros para evitar cargas accidentales muy grandes.
- `catalog(...)` obtiene un snapshot estructural acotado sin descargar documentos.
- Las operaciones aceptan cancelación cooperativa y respetan la interrupción del hilo.
- `NativeDataExplorerPanel` usa el constructor centralizado de URI y limpia la contraseña después de construirla.
- Se añadió `MongoNativeClientTest` para URI, codificación de credenciales y límites.

## Verificación realizada

- `build.ps1`: compilación completa correcta.
- Compilación dirigida de `MongoNativeClientTest`: correcta.
- La ejecución Java en este entorno se queda bloqueada incluso en pruebas estáticas; se interrumpió y no se declara como prueba runtime aprobada.
- La validación contra MongoDB real, TLS, roles, Atlas y versiones del driver todavía está pendiente.

## Pendientes prioritarios

1. Ejecutar pruebas reales del adaptador MongoDB con roles de solo lectura, lectura/escritura, TLS y Atlas.
2. Integrar bases y colecciones MongoDB al árbol de conexiones sin presentarlas como tablas relacionales.
3. Añadir CRUD seguro, agregaciones y Explain con límites y permisos explícitos.
4. Completar RLS, publicaciones y mantenimiento de PostgreSQL, además de pruebas reales Oracle.
5. Integrar la resolución de tres vías con despliegues controlados y mejorar catálogos/diagramas grandes.

Estos pendientes también están reflejados en [ADISDB_PLATFORM_ROADMAP.md](../ADISDB_PLATFORM_ROADMAP.md) y en la [matriz de capacidades](DATABASE_ENGINE_CAPABILITIES.md).
