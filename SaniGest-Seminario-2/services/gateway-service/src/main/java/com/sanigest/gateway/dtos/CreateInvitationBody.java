package com.sanigest.gateway.dtos;

import com.sanigest.validation.ValidEmail;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.Set;

/**
 * Cuerpo REST de {@code POST /companies/{companyId}/invitations}. Solo {@code email} y {@code role}: la empresa
 * sale de la ruta y el invitador, el token, el estado y las fechas los determina Company Service.
 * <p>
 * El controlador construye este registro a partir del objeto JSON y rechaza cualquier otra propiedad
 * ({@link #ALLOWED_PROPERTIES}): no hay asignación masiva, independientemente de la configuración global de
 * Jackson. Esta validación es de forma; Company Service vuelve a aplicar todas las reglas.
 */
public record CreateInvitationBody(
    @NotBlank(message = "Es obligatorio")
    @Size(max = 254, message = "Debe tener como máximo 254 caracteres")
    @ValidEmail
    String email,

    @NotBlank(message = "Es obligatorio")
    @Pattern(regexp = ROLE_PATTERN, message = "valor inválido. Valores permitidos: " + ROLE_VALUES)
    String role
) {
    public static final Set<String> ALLOWED_PROPERTIES = Set.of("email", "role");
    static final String ROLE_VALUES = "[OWNER, ADMIN, BILLER, CASHIER, SELLER, PURCHASING_MANAGER, ACCOUNTANT, VIEWER]";
    static final String ROLE_PATTERN = "OWNER|ADMIN|BILLER|CASHIER|SELLER|PURCHASING_MANAGER|ACCOUNTANT|VIEWER";

    /** Sin el correo, para que un log accidental no registre datos personales. */
    @Override
    public String toString() {
        return "CreateInvitationBody[role=" + role + "]";
    }
}
