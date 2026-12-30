package com.sanigest.gateway.dtos;

/** One of the collection's payment methods: {@code paymentId} is the invoice payment created ({@code null} if it applied no amount). */
public record CashTenderBody(String method, String amount, String reference, String paymentId) {}
