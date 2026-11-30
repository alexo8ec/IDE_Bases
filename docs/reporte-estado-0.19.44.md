# AdisDB 0.19.44 — avance de Git por proyectos

## Implementado en esta entrega

- **`.gitignore` visual:** desde **Git → Automatización del proyecto…** se genera una lista segura para secretos, archivos locales, IDE, temporales y registros. Se puede revisar y modificar antes del commit.
- **Snapshots seguros:** se puede guardar un inventario portable del espacio de trabajo en `snapshots/workspace-snapshot.json`, listo para revisarse y versionarse. No incluye contraseñas, resultados ni contenido de consultas.
- **Plantilla por motor:** crea `migrations/`, `seeds/`, `rollback/`, `objects/` y `PLANTILLA_PROYECTO.md` para organizar cambios de SQL, datos iniciales y objetos.
- **Protección contra secretos:** antes de preparar todo o crear un commit se revisan tokens GitHub, claves AWS, claves privadas, contraseñas, tokens y JDBC con credenciales. AdisDB permite continuar solo con confirmación explícita.
- **Git LFS:** genera `.gitattributes` con reglas revisables para ZIP, bases locales y respaldos grandes. La instalación de Git LFS queda bajo control del usuario y no se ejecuta silenciosamente.
- **CI/CD inicial:** crea `.github/workflows/adisdb.yml` para revisar espacios, detectar secretos y enumerar scripts SQL en cada push o pull request. No conecta bases ni publica secretos.
- **Archivos de proyecto visibles:** el explorador reconoce SQL, Markdown, JSON, YAML, propiedades, `.gitignore` y `.gitattributes`; se pueden abrir, revisar y guardar sin salir de AdisDB.
- **Flujo de consultas:** las pestañas SQL se guardan en el proyecto, quedan enlazadas a archivos y aparecen en Cambios Git para revisar y confirmar.

## Flujo recomendado

```text
Editar SQL → Git → Automatización del proyecto → revisar archivos
→ Guardar consultas → detectar secretos → Preparar todo
→ revisar Cambios Git → Commit → Cambiar rama → Fusionar → Enviar
```

## Todavía falta

1. Generar automáticamente migraciones y rollback a partir de cambios visuales de tablas, vistas y objetos.
2. Generar seeds desde filas seleccionadas y datos iniciales con límites y anonimización.
3. Comparar automáticamente el catálogo de la base conectada contra el repositorio y producir un diff revisable.
4. Unificar en un mismo panel el diff de archivos, objetos de base y estado de migraciones.
5. Integrar proveedores CI/CD adicionales y secretos mediante almacenes externos, sin guardarlos en el repositorio.
6. Ejecutar y verificar Git LFS de forma opcional cuando el usuario confirme que el cliente está instalado.
7. Pruebas de integración por versión de cada motor y permisos reales para validar scripts antes de un push.

La entrega no hace commits, pushes, migraciones ni cambios de base de datos automáticamente: cada operación de riesgo continúa requiriendo revisión y confirmación.
