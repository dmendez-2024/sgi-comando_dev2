# Requerimientos — pantalla informativa

17 de noviembre de 2026. Ajuste visual según los tokens y tipografía del piloto CAJ-STD-UI-001 v1.1.

## Hallazgo y alcance

Requerimientos figura en Sidebar, pero App.tsx lo resolvía mediante Placeholder. No existe una pantalla operativa de requerimientos con filtros, tabla o detalle. La recomendación inicial de trabajar esos elementos fue imprecisa y se corrigió al revisar el código.

Se crea una presentación informativa específica para esa opción del menú: Inter local, tarjeta de radio 16, título de 24, cuerpo de 14, espaciado por tokens e icono decorativo FileClock en tono neutro. Conserva exactamente el mensaje original del Placeholder. No se agregan estados, botones, datos, consultas ni acciones. App.tsx selecciona esa presentación para la opción Requerimientos; las demás opciones continúan usando el Placeholder original, sin cambios.

## Verificación

Comparación automática de App.tsx: idéntico a HEAD al retirar la importación y la rama de presentación de Requerimientos. Placeholder.tsx sigue idéntico a HEAD; el párrafo de la nueva vista coincide con el original. Tokens válidos; check:ui-pilot, TypeScript/Vite y git diff --check correctos. Continúa la advertencia de Vite por tamaño de chunks.

Frontend local actualizado y comprobado por HTTP en localhost:5173, CSS index-BfFWOuBi.css. No se acredita inspección visual en navegador ni prueba móvil o zoom de esta pantalla. La implementación funcional de Requerimientos sigue fuera del alcance de esta etapa.
