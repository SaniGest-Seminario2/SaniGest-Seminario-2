package com.sanigest.billing.dtos.result;

import com.sanigest.billing.enums.status.ElectronicStatus;

/** @param message reason for the rejection or remark; {@code null} if there is none */
public record ElectronicVoidResult(ElectronicStatus status, String message) {}
