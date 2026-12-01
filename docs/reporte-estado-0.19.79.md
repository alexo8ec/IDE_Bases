# Informe de estado de AdisDB 0.19.79

**Corte documentado:** 1 de diciembre de 2026  
**Estado:** compilado y listo para publicación de Windows  
**Paquete:** [AdisDB-win64.zip](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/AdisDB-win64.zip)  
**Manifiesto:** [dist/update-manifest.json](https://raw.githubusercontent.com/alexo8ec/IDE_Bases/main/dist/update-manifest.json)

## Cambios verificables

- El diagrama ER muestra una barra de progreso en la franja inferior mientras lee objetos, genera tarjetas por lotes o carga relaciones.
- La barra se oculta al terminar, cancelar o fallar la operación; la ventana permanece disponible para revisar el resultado.
- La organización sigue usando alturas reales y separación fija para evitar superposición en catálogos grandes.
- PostgreSQL y Oracle usan consultas nativas de catálogo para relaciones, reduciendo el número de llamadas JDBC en diagramas grandes.
- MongoDB mantiene el árbol documental con bases y **Colecciones**, sin acciones relacionales incompatibles.

## Verificación

- `build.ps1`: compilación completa correcta.
- Compilación de las 126 fuentes de prueba correcta.
- Pruebas dirigidas de `ForeignKeyDefinitionTest` y `MongoCatalogSupportTest` compiladas correctamente.
- Manifiesto y SHA-256 del paquete estable coherentes con `VERSION`.
- Las pruebas runtime con ventanas o servidores reales siguen pendientes en este entorno.

## Pendiente

1. Validar la carga de relaciones con PostgreSQL y Oracle reales y permisos mínimos.
2. Probar la barra de progreso con catálogos de más de 500 tablas en una sesión gráfica.
3. Completar navegación/zoom y operaciones documentales nativas de MongoDB.
4. Publicar el paquete en el remoto cuando vuelva a estar disponible la conectividad con GitHub.
