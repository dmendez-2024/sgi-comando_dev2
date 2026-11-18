-- Comunicación: la sala de los mensajes unidireccionales (anónimos) pasa a llamarse "Cajamarca P.S.".
-- V152 la creó como "Cajamarca"; no se edita V152 porque ya está aplicada en otros ambientes.
UPDATE communication_room
   SET name = 'Cajamarca P.S.', updated_at = now()
 WHERE code = 'COMANDO_DIFUSION' AND source = 'COMANDO_BROADCAST';
