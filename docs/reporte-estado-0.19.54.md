# AdisDB 0.19.54 — Carga rápida de relaciones ER

- La carga de claves foráneas se realiza en una sola tarea agrupada, en lugar de crear una tarea por tabla.
- Se muestra el progreso `n/total` mientras se consulta el catálogo.
- Se elimina el repintado repetido y se reconstruyen las relaciones una sola vez al terminar.
- Las cargas anteriores quedan invalidadas cuando se actualiza el catálogo, evitando resultados mezclados.
- Se mantiene el menú único de exportación para PNG, JPG y PDF.
