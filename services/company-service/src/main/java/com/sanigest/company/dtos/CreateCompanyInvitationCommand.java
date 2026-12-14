package com.sanigest.company.dtos;

import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.utils.EmailNormalizer;
import com.sanigest.validation.ValidEmail;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Solicitud interna para crear una invitación. Solo contiene lo que el actor elige: el invitador, el token,
 * el estado y las fechas los determina el servicio.
 * <p>
 * Las anotaciones sirven a una futura capa de transporte; {@code CompanyInvitationService} vuelve a validar
 * todo porque puede invocarse desde otros componentes internos.
 */
public record CreateCompanyInvitationCommand(
    @NotNull @Positive Long companyId,
    @NotBlank @Size(max = EmailNormalizer.MAX_LENGTH) @ValidEmail String email,
    @NotNull CompanyRole role
) {
    /** Sin el correo, para que un log accidental no registre datos personales. */
    @Override
    public String toString() {
        return "CreateCompanyInvitationCommand[companyId=" + companyId + ", role=" + role + "]";
    }
}
