package com.sanigest.architecture.tidy.controllers;

public class SaleController {
    public record Body(String id) {}

    public Body get() {
        return new Body("1");
    }
}
