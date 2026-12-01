# Informe de estado de AdisDB 0.19.80

**Corte documentado:** 1 de diciembre de 2026  
**Estado:** compilado y listo para publicación de Windows  
**Paquete:** [AdisDB-win64.zip](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/AdisDB-win64.zip)  
**Manifiesto:** [dist/update-manifest.json](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/update-manifest.json)

## Cambios verificables

- El diagrama ER muestra una barra de progreso durante la lectura de objetos, la generación por lotes y la carga de relaciones.
- La organización por alturas reales evita superposición y la ventana sigue disponible mientras se procesa el catálogo.
- La navegación de diagramas grandes no añade botones a la barra: Ctrl+Inicio vuelve al inicio, Ctrl+Fin va al extremo final, el botón central desplaza el lienzo y el menú contextual permite centrar o volver al inicio.
- PostgreSQL y Oracle usan consultas nativas de catálogo para relaciones, reduciendo llamadas JDBC en diagramas grandes.
- MongoDB mantiene el árbol documental con bases y **Colecciones**, sin acciones relacionales incompatibles.

## Verificación

- `build.ps1`: compilación completa correcta.
- Compilación de las 126 fuentes de prueba correcta.
- Pruebas dirigidas de `ForeignKeyDefinitionTest` y `MongoCatalogSupportTest` compiladas correctamente.
- El paquete Windows 0.19.80 y el manifiesto se generan con la misma versión; el SHA-256 del paquete estable coincide con el manifiesto.
- Las pruebas runtime con ventanas o servidores reales no se ejecutaron en este entorno.

## Pendiente

1. Validar la navegación y la generación con catálogos de más de 500 tablas en una sesión gráfica real.
2. Validar relaciones PostgreSQL y Oracle con servidores reales y permisos mínimos.
3. Completar operaciones documentales nativas de MongoDB y adaptadores avanzados de PostgreSQL/Oracle.
4. Completar comparación base/repositorio/cambios locales, sandbox de migraciones y CI/CD controlado.
5. Publicar el paquete en el remoto cuando vuelva a estar disponible la conectividad con GitHub.
