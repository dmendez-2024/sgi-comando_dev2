package com.cajamarca.sgi.comando.communication;

import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;
import java.util.UUID;
import org.eclipse.microprofile.config.ConfigProvider;

/**
 * Salas de Comunicación. "Monitor Consola" recibe los mensajes de la Consola OBSINT; "Cajamarca P.S." recibe los mensajes
 * unidireccionales (anónimos) de la pantalla Comunicación. Conviven; en SGI Operador, Cajamarca P.S. va primero (sort_order).
 */
@ApplicationScoped
public class CommunicationRooms {
    public static final String MONITOR_CONSOLE_CODE = "MONITOR_CONSOLA";
    public static final String MONITOR_CONSOLE_NAME = "Monitor Consola";
    public static final String BROADCAST_CODE = "COMANDO_DIFUSION";
    /** Nombre de la sala de mensajes unidireccionales (V152 la creó como "Cajamarca"; V162 la renombra). */
    public static final String BROADCAST_DEFAULT_NAME = "Cajamarca P.S.";

    /**
     * Sala por defecto de la instancia para los mensajes de la Consola OBSINT. La crea la migración V125; si falta (otra
     * instancia o base nueva) se crea aquí, sin duplicarla aunque dos envíos coincidan.
     */
    public UUID monitorConsole(UUID instanceCountryId) {
        UUID existing = find(instanceCountryId);
        if (existing != null) return existing;
        CommunicationRoom.getEntityManager().createNativeQuery("""
            insert into communication_room(id,instance_country_id,code,name,source,is_default,active,sort_order,created_at,updated_at)
            values (:id,:tenant,:code,:name,:source,true,true,10,now(),now())
            on conflict do nothing""")
            .setParameter("id", UUID.randomUUID()).setParameter("tenant", instanceCountryId)
            .setParameter("code", MONITOR_CONSOLE_CODE).setParameter("name", MONITOR_CONSOLE_NAME)
            .setParameter("source", CommunicationRoom.SOURCE_OBSINT_CONSOLE).executeUpdate();
        UUID created = find(instanceCountryId);
        if (created == null) throw new IllegalStateException("No fue posible crear la sala Monitor Consola.");
        return created;
    }

    /**
     * Sala "Cajamarca" de la instancia (mensajes unidireccionales). La crea la migración V152; si falta se crea aquí con el
     * nombre de {@code sgi.communication.broadcast-room-name}. No es la sala por defecto: esa sigue siendo Monitor Consola.
     */
    public CommunicationRoom broadcast(UUID instanceCountryId) {
        CommunicationRoom existing = findBroadcast(instanceCountryId);
        if (existing != null) return existing;
        String name = ConfigProvider.getConfig().getOptionalValue("sgi.communication.broadcast-room-name", String.class)
            .map(String::trim).filter(s -> !s.isEmpty()).orElse(BROADCAST_DEFAULT_NAME);
        CommunicationRoom.getEntityManager().createNativeQuery("""
            insert into communication_room(id,instance_country_id,code,name,source,is_default,active,sort_order,created_at,updated_at)
            values (:id,:tenant,:code,:name,:source,false,true,0,now(),now())
            on conflict do nothing""")
            .setParameter("id", UUID.randomUUID()).setParameter("tenant", instanceCountryId)
            .setParameter("code", BROADCAST_CODE).setParameter("name", name)
            .setParameter("source", CommunicationRoom.SOURCE_COMANDO_BROADCAST).executeUpdate();
        CommunicationRoom created = findBroadcast(instanceCountryId);
        if (created == null) throw new IllegalStateException("No fue posible crear la sala " + name + ".");
        return created;
    }

    private static CommunicationRoom findBroadcast(UUID instanceCountryId) {
        return CommunicationRoom.<CommunicationRoom>find("instanceCountryId=?1 and code=?2", instanceCountryId, BROADCAST_CODE)
            .firstResult();
    }

    /** La sala MONITOR_CONSOLA; si otra sala quedó como predeterminada antes, esa. */
    private static UUID find(UUID instanceCountryId) {
        List<?> rows = CommunicationRoom.getEntityManager().createNativeQuery("""
            select id from communication_room where instance_country_id=:tenant and (code=:code or is_default)
            order by case when code=:code then 0 else 1 end limit 1""")
            .setParameter("tenant", instanceCountryId).setParameter("code", MONITOR_CONSOLE_CODE).getResultList();
        if (rows.isEmpty()) return null;
        Object id = rows.getFirst();
        return id instanceof UUID uuid ? uuid : UUID.fromString(id.toString());
    }
}
