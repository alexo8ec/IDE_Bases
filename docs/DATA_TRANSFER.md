# Data Transfer Center — estado verificable

La copia de una tabla está integrada en el explorador de objetos y funciona en segundo plano. Traduce tipos JDBC, conserva claves primarias, copia por lotes y permite reanudar por clave primaria.

## Políticas

- **STRICT:** detiene la operación si una expresión o tipo no tiene equivalencia segura.
- **COMPATIBLE:** traduce equivalencias seguras y registra cada omisión.
- **BEST_EFFORT:** continúa ante elementos no portables, pero marca la copia como no exacta.

La política se selecciona antes de ejecutar. Los defaults se deciden por columna; un error de `updated_at` no elimina los defaults válidos de la tabla.

Cuando se marca **Reemplazar**, la operación usa staging y un intercambio controlado. Si el motor no ofrece un renombrado confiable, la operación se rechaza sin borrar la tabla existente.

## Estado pendiente

Copiar varias tablas, esquemas y bases completas, staging/intercambio atómico, transferencias masivas con checkpoints persistentes y verificación FULL requieren la siguiente fase. No se presentan como terminados.
