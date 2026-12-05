# Benchmarks reproducibles

No se inventan cifras. Cada benchmark debe registrar hardware, motor, versión, driver, latencia, cantidad de objetos/filas, duración, memoria máxima, errores y resultado de verificación.

El repositorio ya dispone de mediciones de consultas y operaciones en segundo plano. Los catálogos de 100/500/1.000/5.000 tablas y las transferencias de 10.000+ filas requieren laboratorios con motores reales disponibles.

## Primer corte Project Excellence

**0.19.132 · medición antes/después `NOT_RUN`.** Las pruebas de integración con 25 005 filas y 901 tarjetas ER verifican resultados y límites del escenario. Sus registros actuales carecen de series comparables de latencia y memoria.

| Flujo | Tamaños iniciales | Medición |
|---|---|---|
| Carga de catálogo y diagramas | 100, 500, 1 000 y 5 000 tablas sintéticas | Tiempo al primer nodo, p50/p95 hasta completar, pico de memoria y cancelación |
| Cuadrícula, comparación y transferencia | 10 000 y 100 000 filas, claves simples y compuestas | Tiempo a primera página, p95 de navegación, filas/s, memoria máxima, filas faltantes y duplicadas |
| Respaldo y restauración | Datos Unicode, binarios, índices, identidades y CHECK | Tiempo y tamaño de respaldo, tiempo de recuperación, verificación por filas y estructura |

Fija base, datos, índice, driver, hardware, SO, red, configuración, estado de caché y edición de cada producto. Verifica que ambos productos lean o escriban el mismo alcance y repite en frío y en caliente. Guarda muestras, cantidad de repeticiones, mediana, p95 y fallos. Usa `UNKNOWN` si falta licencia, servidor equivalente o una opción reproducible.
