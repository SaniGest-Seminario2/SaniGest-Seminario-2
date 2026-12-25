package com.sanigest.billing.client;

import com.sanigest.billing.enums.ElectronicStatus;

/** @param message motivo del rechazo u observación; {@code null} si no hay */
public record ElectronicVoidResult(ElectronicStatus status, String message) {}
