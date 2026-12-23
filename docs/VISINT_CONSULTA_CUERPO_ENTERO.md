# Consulta a VISINT: foto de cuerpo entero en el relevo

**De:** SGI: Comando · **Para:** equipo VISINT · **Fecha:** 2026-12-22

## Contexto

Queremos enviar a VISINT la foto de cuerpo entero del agente que entra en el relevo. Hoy ya enviamos su rostro (`domain=face`), con la foto registrada del agente como referencia.

Cada petición a `POST /v1/evidence/validate` lleva actualmente:

- `image`: la foto del agente.
- `referenceImages` y `referenceIds`: de 1 a 5 fotos de referencia.
- `domain`: `site`, `face` o `credential`.
- `matchThreshold`: umbral de decisión, de 0 a 1.

## Preguntas

1. ¿Pueden evaluar una foto de cuerpo entero? ¿Qué revisan: que sea una persona de cuerpo completo, el uniforme, las prendas faltantes?
2. ¿Qué valor enviamos en `domain`?
3. ¿Se puede enviar solo `image`, sin `referenceImages`? Si no, ¿qué referencias necesitan (fotos del uniforme, cuántas, con qué encuadre)?
4. ¿`matchThreshold` sigue siendo obligatorio? ¿Qué umbral recomiendan?
5. ¿Qué `status` y `reasonCode` devuelven en este caso (sin persona, cuerpo cortado, uniforme incompleto, foto oscura o borrosa)?
6. ¿Devuelven el detalle de qué falló o solo cumple / no cumple?
7. ¿Nos pueden dar un ejemplo de petición y respuesta?
