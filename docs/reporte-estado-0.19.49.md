# AdisDB 0.19.49 — Diagrama ER desde el explorador

## Implementado

- Clic derecho sobre la conexión, base de datos, grupo de tablas o tabla → **Diagrama entidad-relación**.
- El comando abre el Diseñador de esquemas, incorpora las tablas disponibles y carga sus claves foráneas como relaciones.
- El diagrama puede exportarse como **PNG**, **JPG/JPEG** o **PDF**.
- El PDF se genera como una página ajustada al diagrama completo; las imágenes incluyen las tablas, relaciones, colores y cuadrícula.
- La generación solo lee metadatos y no modifica la base de datos.

## Nota

Solo se dibujan relaciones declaradas como claves foráneas. Las relaciones implícitas por nombres de columnas no se inventan para evitar diagramas incorrectos.
