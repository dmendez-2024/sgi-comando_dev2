# Selección nativa y combobox accesible

Referencia: MANUAL_UI_UX.md §7.5 (Selección), §10 (teclado completo) y CAJ-STD-UI-001 v1.1 §5.12 y §5.16 (opción activa por teclado). Home/End se incorporan como comportamiento del componente; el manual no los enumera expresamente para combobox.

## Cambios

- `SearchableSelect` conserva los props de los consumidores. Si `showSearch={false}`, renderiza `ui/Select.tsx`: un `<select>` nativo con tokens, nombre accesible, opciones y estados deshabilitados. No se clasifica automáticamente un catálogo por su tamaño actual: los catálogos con búsqueda la conservan aunque hoy tengan pocas filas.
- Las listas de Tipo, Estado y demás opciones ya marcadas sin búsqueda pasan al control nativo. Se corrigen además los dos catálogos cortos de estados objetivo/de referencia de Nexus; el catálogo de objetos conserva la búsqueda.
- El combobox permite abrir con Enter, Espacio y flechas. Con la búsqueda abierta, las flechas recorren opciones habilitadas; Home/End van a los extremos; Enter confirma la activa; Escape cancela y devuelve foco; Tab cierra y continúa. Filtrar o recorrer opciones no ejecuta `onChange`.
- El foco permanece en la búsqueda mientras `aria-activedescendant` identifica la opción activa. La lista usa `listbox`/`option`, selección y estado deshabilitado. El filtro ignora tildes y mayúsculas y una región de estado anuncia el número de resultados. Sin coincidencias ni opciones habilitadas, Enter no selecciona. Se conserva la selección controlada al cancelar.
- La opción activa por teclado tiene superficie seleccionada y contorno de foco; hover y selección conservan los estilos existentes. Los selectores nativos comparten tokens, flecha y estados de foco/deshabilitado.
- Las listas mantienen valores, callbacks, filtros dependientes, permisos y solicitudes originales. No se agregan consultas al escribir: este componente filtra las opciones que ya recibe. La regla de 3 caracteres/250 ms se aplica a una búsqueda remota cuando exista ese contrato; no se impone a los catálogos locales.

## Verificación

`npm run test:ui-selection` con Vite activo (por defecto `http://localhost:5174`) y Playwright/Chromium disponibles. Las variables `UI_TEST_URL`, `PLAYWRIGHT_MODULE` y `UI_TEST_BROWSER` permiten usar otro puerto y el navegador instalado. Véase también `npm run test:ui-focus` para regresión de paneles, confirmaciones y menú.

Las pruebas usan un fixture aislado sin escribir datos reales y cubren: flechas y opciones deshabilitadas, extremos, Enter y único callback, retorno de foco, selección previa, búsqueda sin tildes, cuenta de resultados, vacío, Escape, clic, Tab, cambio de opciones y referencias ARIA válidas, selectores nativos con valores y dependencias a 1440/390/320 px en claro y oscuro. Los atributos ARIA y las regiones vivas se verifican en navegador; esto no sustituye una evaluación auditiva con lector de pantalla.

La migración a portales para todos los desplegables y la adopción completa del kit permanecen fuera de este bloque.
