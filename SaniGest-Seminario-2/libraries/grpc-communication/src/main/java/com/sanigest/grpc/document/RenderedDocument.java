package com.sanigest.grpc.document;

/** A complete file: its name with the extension, its type and its bytes. */
public record RenderedDocument(String fileName, String contentType, byte[] content) {

    /** Without the content nor the name, which may have the customer's. */
    @Override
    public String toString() {
        return "RenderedDocument[contentType=" + contentType + ", size=" + content.length + "]";
    }
}
