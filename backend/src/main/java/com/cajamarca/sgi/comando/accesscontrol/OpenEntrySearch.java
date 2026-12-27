package com.cajamarca.sgi.comando.accesscontrol;

import jakarta.persistence.EntityManager;

import java.text.Normalizer;
import java.util.*;

/**
 * Ingresos abiertos de un Punto por identificación, nombres o placa, sin límite de antigüedad: Registros del Punto lista
 * 48 h y un ingreso anterior que nadie cerró solo se puede encontrar aquí para registrar su salida tardía.
 */
final class OpenEntrySearch {
    private OpenEntrySearch() {}

    static final int MIN_LENGTH = 3;
    private static final int MAX_WORDS = 6;

    /** Se busca solo en los campos que identifican a la persona o al vehículo, no en el resto del formulario. */
    static final String SELECT = """
        select r.id,r.point_id,coalesce(identity.identification,data.identification,data.plate),
               coalesce(identity.first_names,data.first_names),coalesce(identity.last_names,data.last_names),
               a.name,p.name,cast(extract(epoch from r.captured_at)*1000 as bigint),r.record_version,p.object_type
        from operator_logbook_record r
        join logbook_protocol p on p.id=r.protocol_id and p.instance_country_id=r.instance_country_id
        join logbook_accreditation a on a.id=r.accreditation_id and a.instance_country_id=r.instance_country_id
        left join access_control_entry white_entry on white_entry.id=r.white_list_entry_id and white_entry.instance_country_id=r.instance_country_id
        left join access_control_person identity on identity.id=white_entry.person_id and identity.instance_country_id=r.instance_country_id
        left join lateral (
          select string_agg(item.shown,' ' order by item.sort_order) as text,
                 (array_agg(item.shown order by item.sort_order) filter (where item.kind='ID'))[1] as identification,
                 (array_agg(item.shown order by item.sort_order) filter (where item.kind='PLATE'))[1] as plate,
                 (array_agg(item.shown order by item.sort_order) filter (where item.kind='FIRST'))[1] as first_names,
                 (array_agg(item.shown order by item.sort_order) filter (where item.kind='LAST'))[1] as last_names
          from (
            select f.sort_order,case when position('|' in v.value)>0 then split_part(v.value,'|',2) else v.value end as shown,
                   case when lower(f.name) like '%placa%' then 'PLATE'
                        when lower(f.name) like '%identific%' or lower(f.name) like '%cédula%' or lower(f.name) like '%cedula%'
                          or lower(f.name) like '%credencial%' or lower(f.name) like '%documento%' then 'ID'
                        when lower(f.name) like 'nombre%' then 'FIRST'
                        when lower(f.name) like 'apellido%' then 'LAST' end as kind
            from jsonb_each_text(cast(r.field_values_json as jsonb)) v
            join logbook_protocol_field f on cast(f.id as text)=v.key and f.instance_country_id=r.instance_country_id
            where f.field_type in ('TEXTO','DOCUMENTO','CODIGO') or (f.field_type='SELECCION' and f.capture_mode='MANUAL_CAMARA')
          ) item where item.kind is not null and item.shown<>''
        ) data on true
        cross join lateral (
          select lower(translate(concat_ws(' ',identity.identification,identity.first_names,identity.last_names,data.text),
            'ÁÉÍÓÚÜÑáéíóúüñ','AEIOUUNaeiouun')) as value
        ) found
        where r.instance_country_id=:tenant and r.point_id=:point and r.status='INSIDE'
        """;

    /** Palabras de la búsqueda sin tildes ni signos; vacía si es demasiado corta. */
    static List<String> words(String query) {
        String plain = Normalizer.normalize(query == null ? "" : query, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
        List<String> words = Arrays.stream(plain.split("[^a-z0-9]+")).filter(word -> !word.isEmpty()).limit(MAX_WORDS).toList();
        return String.join("", words).length() < MIN_LENGTH ? List.of() : words;
    }

    /** Todas las palabras, en cualquier orden, o el texto seguido sin signos (placa o identificación con guiones). */
    static String sql(int words) {
        StringBuilder all = new StringBuilder();
        for (int index = 0; index < words; index++) all.append(index == 0 ? "" : " and ").append("found.value like :word").append(index);
        return SELECT + " and ((" + all + ") or regexp_replace(found.value,'[^a-z0-9]','','g') like :compact) order by r.captured_at desc limit 20";
    }

    @SuppressWarnings("unchecked")
    static List<Object[]> find(EntityManager em, UUID tenant, UUID point, List<String> words) {
        var query = em.createNativeQuery(sql(words.size())).setParameter("tenant", tenant).setParameter("point", point)
            .setParameter("compact", "%" + String.join("", words) + "%");
        for (int index = 0; index < words.size(); index++) query.setParameter("word" + index, "%" + words.get(index) + "%");
        return query.getResultList();
    }
}
