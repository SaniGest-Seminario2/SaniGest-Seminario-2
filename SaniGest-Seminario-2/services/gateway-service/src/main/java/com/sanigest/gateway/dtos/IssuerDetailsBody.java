package com.sanigest.gateway.dtos;

/** Lo que la DGII exige de la empresa en el documento impreso, además del nombre y el RNC. {@code null} sin valor. */
public record IssuerDetailsBody(String legalName, String address, String municipality, String province, String email) {}
