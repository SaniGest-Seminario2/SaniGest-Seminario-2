package com.sanigest.gateway.dtos;

/** What the DGII requires of the company on the printed document, besides the name and the RNC. {@code null} without a value. */
public record IssuerDetailsBody(String legalName, String address, String municipality, String province, String email) {}
