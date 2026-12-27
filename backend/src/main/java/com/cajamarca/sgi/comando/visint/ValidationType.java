package com.cajamarca.sgi.comando.visint;

import java.util.Locale;
import java.util.Set;

/**
 * Qué valida VISINT en una revisión. Se envía en el campo obligatorio {@code domain} de POST /v1/validate
 * (Guía de integración VISINT): {@code site}, {@code face} o {@code credential}. En SGI se guarda en mayúsculas
 * (visual_review.validation_type).
 * SITE: la foto del lugar contra las fotos estándar (patrulla, consigna, bitácora, puesto del relevo).
 * FACE: el rostro del agente contra su foto registrada en DHO.
 * CREDENTIAL: documento o credencial de una persona contra su modelo (campos DOCUMENTO de los protocolos de Bitácora).
 * UNIFORM: uniforme y presentación del agente (VISINT Porte): fotos de frente y de perfil, sin referencias ni umbral.
 */
public final class ValidationType {
    public static final String SITE = "SITE", FACE = "FACE", CREDENTIAL = "CREDENTIAL", UNIFORM = "UNIFORM";
    public static final Set<String> ALL = Set.of(SITE, FACE, CREDENTIAL, UNIFORM);

    private ValidationType() {}

    /** Valor normalizado; null o vacío es SITE (revisiones anteriores a este campo). */
    public static String of(String value) {
        if (value == null || value.isBlank()) return SITE;
        String v = value.trim().toUpperCase(Locale.ROOT);
        if (!ALL.contains(v)) throw new IllegalArgumentException("Tipo de validación VISINT desconocido: " + value);
        return v;
    }

    /** Valor del campo domain que espera VISINT: site, face, credential o uniform. */
    public static String domain(String value) { return of(value).toLowerCase(Locale.ROOT); }
}
