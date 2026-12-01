# Informe de estado de AdisDB 0.19.81

**Corte documentado:** 1 de diciembre de 2026  
**Estado:** compilado y listo para publicación de Windows  
**Paquete:** [AdisDB-win64.zip](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/AdisDB-win64.zip)  
**Manifiesto:** [dist/update-manifest.json](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/update-manifest.json)

## Cambios verificables

- Database DevOps conserva visible la tabla **Cambios detectados**, aun cuando el panel se abre antes de tener tamaño final.
- El divisor vertical inicia con un área útil para seleccionar objetos y se reajusta después del layout sin ocultar Migración, Rollback ni Tres vías.
- La barra de progreso y la cancelación de lectura permanecen disponibles mientras se compara el catálogo y el repositorio.
- Los diagramas grandes mantienen navegación con Ctrl+Inicio/Ctrl+Fin, desplazamiento con botón central y centrado desde el menú contextual.

## Verificación

- `build.ps1`: compilación completa correcta.
- El código del panel conserva la tabla de cambios, el preview SQL y las tres pestañas en el mismo layout.
- El paquete Windows 0.19.81 y el manifiesto se generan con la misma versión; el SHA-256 del paquete estable coincide con el manifiesto.
- Las pruebas runtime con ventanas o servidores reales no se ejecutaron en este entorno.

## Pendiente

1. Validar visualmente el panel con una comparación real y confirmar selección, preview, rollback y diseño de migración.
2. Validar la generación de diagramas con más de 500 tablas en una sesión gráfica real.
3. Completar adaptadores avanzados, pruebas por versión/permisos y despliegues CI/CD controlados.
4. Publicar el paquete en GitHub cuando vuelva a estar disponible la conectividad con el remoto.
