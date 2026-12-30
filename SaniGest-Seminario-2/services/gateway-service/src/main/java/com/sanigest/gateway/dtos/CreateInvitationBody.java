package com.sanigest.gateway.dtos;

import com.sanigest.validation.ValidEmail;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.Set;

/**
 * REST body of {@code POST /companies/{companyId}/invitations}. Only {@code email} and {@code role}: the
 * company comes from the route and Company Service determines the inviter, the token, the status and the dates.
 * <p>
 * The controller builds this record from the JSON object and rejects any other property
 * ({@link #ALLOWED_PROPERTIES}): there is no mass assignment, regardless of Jackson's global configuration.
 * This validation is of the form; Company Service applies all the rules again.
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

    /** Without the email, so that an accidental log does not record personal data. */
    @Override
    public String toString() {
        return "CreateInvitationBody[role=" + role + "]";
    }
}
