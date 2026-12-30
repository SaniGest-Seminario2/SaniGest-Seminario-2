package com.sanigest.notification.templates;

import com.sanigest.contract.company.event.CompanyInvitationCreatedEvent;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Localized texts of the company invitation that are not in the templates: visible names of the roles, subject and
 * format of the expiration date. Explicit translation per language; it neither modifies Company Service's
 * {@code CompanyRole} enum nor depends on it: it uses the names of the shared contract
 * ({@link CompanyInvitationCreatedEvent#INVITABLE_ROLES}). OWNER is never invited and has no translation here.
 * <p>
 * Each language of the template catalog must have a full entry (the tests check it, and so does
 * {@link #requireComplete()} when the renderer starts).
 */
final class CompanyInvitationLocalization {

    /** Texts of one language. {@code expirationPattern} follows {@link DateTimeFormatter}. */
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
            // 16 de diciembre de 2026 a las 10:30 a. m. (Atlantic time, GMT-4)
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

    /** Visible name of the role, or empty if the role is not invitable or has no translation. */
    static Optional<String> roleDisplayName(String role, String language) {
        if (role == null || !CompanyInvitationCreatedEvent.INVITABLE_ROLES.contains(role)) {
            return Optional.empty();
        }
        return texts(language).map(t -> t.roles().get(role));
    }

    /** Original expiration in the given zone and locale. It neither modifies nor recalculates {@code expiresAt}. */
    static String formatExpiration(Instant expiresAt, ZoneId zone, Locale locale) {
        Texts texts = texts(locale.getLanguage()).orElseThrow();
        return DateTimeFormatter.ofPattern(texts.expirationPattern(), locale).format(expiresAt.atZone(zone));
    }

    /** @throws IllegalStateException if some language does not translate all the invitable roles */
    static void requireComplete() {
        BY_LANGUAGE.forEach((language, texts) -> {
            if (!texts.roles().keySet().equals(CompanyInvitationCreatedEvent.INVITABLE_ROLES)) {
                throw new IllegalStateException("Traducciones de roles incompletas para " + language);
            }
        });
    }
}
