package com.sanigest.billing.client;

import com.sanigest.billing.enums.ElectronicStatus;

/** @param message reason for the rejection or remark; {@code null} if there is none */
public record ElectronicVoidResult(ElectronicStatus status, String message) {}
