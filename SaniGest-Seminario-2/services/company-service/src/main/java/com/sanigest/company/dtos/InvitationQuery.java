package com.sanigest.company.dtos;

import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.InvitationStatus;

/**
 * Filtros del listado de invitaciones. {@code status}/{@code role} nulos = todos; {@code email} nulo = todos
 * (coincidencia exacta del correo normalizado).
 */
public record InvitationQuery(PageQuery page, InvitationStatus status, CompanyRole role, String email, Sort sort) {

    public enum Sort { CREATED_AT_DESC, CREATED_AT_ASC, EXPIRES_AT_ASC, EXPIRES_AT_DESC }

    /** Sin el correo filtrado. */
    @Override
    public String toString() {
        return "InvitationQuery[page=" + page + ", status=" + status + ", role=" + role + ", sort=" + sort + "]";
    }
}
