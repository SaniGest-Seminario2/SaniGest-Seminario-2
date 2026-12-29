package com.sanigest.notification.templates;

import com.sanigest.contract.company.event.CompanyInvitationCreatedEvent;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Textos localizados de la invitación empresarial que no están en las plantillas: nombres visibles de los roles,
 * asunto y formato de la fecha de expiración. Traducción explícita por idioma; no modifica el enum {@code CompanyRole}
 * de Company Service ni depende de él: usa los nombres del contrato compartido
 * ({@link CompanyInvitationCreatedEvent#INVITABLE_ROLES}). OWNER nunca se invita y no tiene traducción aquí.
 * <p>
 * Cada idioma del catálogo de plantillas debe tener una entrada completa (lo comprueban las pruebas y
 * {@link #requireComplete()} al arrancar el renderer).
 */
final class CompanyInvitationLocalization {

    /** Textos de un idioma. {@code expirationPattern} sigue {@link DateTimeFormatter}. */
    record Texts(Map<String, String> roles, String subjectPrefix, String subjectSuffix, String expirationPattern) {}

    private static final Map<String, Texts> BY_LANGUAGE = Map.of(
        "es", new Texts(
            Map.of(
                "ADMIN", "Administrador",
                "BILLER", "Facturador",
                "CASHIER", "Cajero",
                "SELLER", "Vendedor de mostrador",
                "PURCHASING_MANAGER", "Encargado de compras",
                "ACCOUNTANT", "Contador",
                "VIEWER", "Usuario de solo lectura"),
            "Has sido invitado a ", " en SaniGest",
            // 16 de diciembre de 2026 a las 10:30 a. m. (hora del Atlántico, GMT-4)
            "d 'de' MMMM 'de' yyyy 'a las' h:mm a '('vvvv', 'O')'"),
        "en", new Texts(
            Map.of(
                "ADMIN", "Administrator",
                "BILLER", "Biller",
                "CASHIER", "Cashier",
                "SELLER", "Counter seller",
                "PURCHASING_MANAGER", "Purchasing manager",
                "ACCOUNTANT", "Accountant",
                "VIEWER", "Viewer"),
            "You’ve been invited to ", " on SaniGest",
            // December 16, 2026 at 10:30 AM (Atlantic Time, GMT-4)
            "MMMM d, yyyy 'at' h:mm a '('vvvv', 'O')'"));

    private CompanyInvitationLocalization() {}

    static Optional<Texts> texts(String language) {
        return Optional.ofNullable(BY_LANGUAGE.get(language));
    }

    /** Nombre visible del rol, o vacío si el rol no es invitable o no tiene traducción. */
    static Optional<String> roleDisplayName(String role, String language) {
        if (role == null || !CompanyInvitationCreatedEvent.INVITABLE_ROLES.contains(role)) {
            return Optional.empty();
        }
        return texts(language).map(t -> t.roles().get(role));
    }

    /** Expiración original en la zona y el locale indicados. No modifica ni recalcula {@code expiresAt}. */
    static String formatExpiration(Instant expiresAt, ZoneId zone, Locale locale) {
        Texts texts = texts(locale.getLanguage()).orElseThrow();
        return DateTimeFormatter.ofPattern(texts.expirationPattern(), locale).format(expiresAt.atZone(zone));
    }

    /** @throws IllegalStateException si algún idioma no traduce todos los roles invitables */
    static void requireComplete() {
        BY_LANGUAGE.forEach((language, texts) -> {
            if (!texts.roles().keySet().equals(CompanyInvitationCreatedEvent.INVITABLE_ROLES)) {
                throw new IllegalStateException("Traducciones de roles incompletas para " + language);
            }
        });
    }
}
