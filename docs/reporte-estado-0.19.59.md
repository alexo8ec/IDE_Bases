# AdisDB 0.19.59 — Agrupación clara de conexiones

- Los grupos del explorador muestran solo el nombre visible del motor y su cantidad: `MySQL (2)`, `SQL Server (1)`.
- El identificador interno del grupo ya no aparece en pantalla.
- Cada conexión permanece como un nodo independiente dentro de su motor y puede activarse sin mezclar sesiones.
- La parte inferior del explorador se divide en un contador total de conexiones y el botón `Actualizar`.
- El contador se actualiza al conectar, desconectar o reemplazar una sesión.

La compilación de escritorio se verificó correctamente. La validación visual recomendada es abrir dos conexiones MySQL y una SQLite para confirmar los grupos y el total.
