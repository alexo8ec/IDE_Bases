# AdisDB 0.19.48 — Diagramas entidad-relación exportables

## Implementado

- El Diseñador de esquemas incorpora **Generar ER completo**.
- La acción agrega todas las tablas disponibles de la base seleccionada al lienzo y conserva la distribución visual existente.
- Las claves foráneas se leen desde la base y se representan como relaciones entre tarjetas, con columnas y dirección de la relación.
- Se añadió **Exportar imagen…** para guardar el diagrama completo como PNG, incluyendo tablas, relaciones, colores y cuadrícula.
- El tamaño de la captura incluye todo el lienzo, no solo el área visible del panel.

## Uso

1. Abre **Herramientas avanzadas → Diseñador de esquemas**.
2. Selecciona la base de datos.
3. Pulsa **Generar ER completo**.
4. Revisa o acomoda las tablas y pulsa **Exportar imagen…**.

La generación es de lectura: no modifica la base de datos. Las relaciones que no estén declaradas como claves foráneas no pueden inferirse de forma segura y no se dibujan automáticamente.
