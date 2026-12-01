# Informe de estado de AdisDB 0.19.101

**Corte documentado:** 1 de diciembre de 2026<br>
**Entrega:** catálogo profesional de particiones nativas y continuidad de Database DevOps<br>
**Estado:** compilación y paquete Windows generados localmente; publicación Git pendiente del usuario<br>
**Paquete:** `dist/AdisDB-0.19.101-win64.zip`<br>
**SHA-256:** `2e8bea26bf719d0d7b65bc9ce927e3de203558a095a024035d97bfbd4755ae81` (coincide con `dist/update-manifest.json`)<br>
**Tamaño:** 39.735.976 bytes

## Cambios verificables

- MySQL y MariaDB enumeran particiones desde `INFORMATION_SCHEMA.PARTITIONS`, omitiendo la fila resumen de tablas no particionadas y conservando el orden de tabla y posición.
- PostgreSQL enumera particiones declarativas mediante `pg_inherits`, `pg_class` y `pg_namespace`; la lectura amplia excluye namespaces del sistema y la lectura por esquema conserva el filtro solicitado.
- Oracle enumera particiones visibles desde `ALL_TAB_PARTITIONS`, respetando el propietario y los permisos efectivos del usuario.
- `DatabaseAdapter.ObjectGroup.PARTITIONS` y `MetadataCatalog.Capability.PARTITIONS` hacen explícita la capacidad; los adaptadores no anuncian particiones para motores que no tienen una ruta nativa implementada.
- `PartitionCatalogAdapterTest` valida las consultas de catálogo, la exclusión de resúmenes y la matriz de capacidades sin simular una conexión de producción.
- Database DevOps mantiene la lectura del catálogo en una conexión auxiliar de solo lectura, permite cancelar la comparación y deja visible la tabla de cambios y la revisión de tres vías.
- La comparación conserva una fuente base, repositorio/HEAD y espacio local con alturas mínimas legibles; el paquete incluye las correcciones de visibilidad de la entrega anterior.

## Verificación ejecutada

- `build.ps1`: compilación correcta con JDK 17.
- `test.ps1`: batería completa finalizada con todas las pruebas reportadas como `OK`, incluyendo `PartitionCatalogAdapterTest`, `DatabaseDevOpsPanelTest`, `ThreeWayReviewPanelTest`, `AiClientTest` y `PackagedVersionTest`.
- Después del ajuste final de cancelación se repitieron compilación y las regresiones focalizadas `PartitionCatalogAdapterTest`, `DatabaseDevOpsPanelTest` y `ThreeWayReviewPanelTest`, todas en `OK`.
- `package.ps1 -Channel STABLE`: aplicación portable Windows generada correctamente.
- El ZIP contiene `app/adisdb-version.txt` con `0.19.101`; el hash calculado coincide con el manifiesto local.
- Durante la prueba gráfica aparece el aviso conocido de Swing `BasicTabbedPaneUI` en modo headless después de `AppearanceTest`; la prueba sigue reportando `AppearanceTest: OK` y la batería termina correctamente.

## Cómo usar Database DevOps

1. Abre una conexión y selecciona **Comparación → Database DevOps**.
2. Elige el proyecto SQL y la base conectada. **Comparar ahora** lee el catálogo en segundo plano y muestra el progreso; la conexión principal puede seguir utilizándose.
3. Revisa **Cambios detectados**, marca los objetos que quieras incluir y selecciona una fila para revisar su SQL y rollback.
4. En **Tres vías**, compara Base conectada, Repositorio / HEAD y Espacio local. En caso de conflicto, elige de forma explícita la fuente que debe conservarse.
5. Pulsa **Diseñar migración** para generar `up.sql`, `down.sql`, `verify.sql` y `metadata.json`. AdisDB solo prepara archivos revisables; no aplica cambios automáticamente.

## Limitaciones y pendientes

- La cobertura de particiones es parcial: todavía no declara subparticiones, particiones por intervalo ni jerarquías multinivel como capacidades terminadas.
- Faltan laboratorios reales por versión, edición y permisos para confirmar el comportamiento de cada catálogo en servidores desplegados; las pruebas actuales son de contrato y fixtures controlados.
- La comparación no despliega ni ejecuta migraciones por sí sola. Los cambios destructivos y los conflictos requieren revisión humana.
- La lectura auxiliar depende de que el perfil permita otra sesión JDBC; si el servidor o el límite de conexiones lo impide, la interfaz informa la espera o utiliza la ruta de respaldo controlada.
- La publicación remota no se ejecutó desde esta sesión. Para que el actualizador ofrezca esta entrega, el usuario debe añadir, confirmar y subir `dist/AdisDB-0.19.101-win64.zip` y `dist/update-manifest.json` junto con las fuentes y esta documentación.
