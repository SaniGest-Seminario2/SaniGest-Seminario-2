package com.sanigest.billing.policy;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.dtos.command.AttachSupportCommand;
import com.sanigest.validation.ValidationErrors;

import java.util.Arrays;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class SupportPolicyTest {

    private static final byte[] PDF = {'%', 'P', 'D', 'F', '-', '1'};
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0};

    private static boolean valid(String name, String type, byte[] content) {
        var errors = new ValidationErrors();
        SupportPolicy.validate(new AttachSupportCommand(10, UUID.randomUUID(), name, type, content), errors);
        return !errors.hasErrors();
    }

    @Test
    void acceptsOnlyFilesWhoseContentMatchesTheirType() {
        assertTrue(valid("a.pdf", "application/pdf", PDF));
        assertTrue(valid("a.png", "image/png", PNG));
        assertTrue(valid("a.jpg", "image/jpeg", JPEG));
        assertFalse(valid("a.pdf", "application/pdf", "<html>".getBytes()));
        assertFalse(valid("a.png", "image/png", JPEG));
        assertFalse(valid("a.html", "text/html", PDF));
        assertFalse(valid("a.pdf", "application/pdf", new byte[] {'%', 'P'}));
    }

    @Test
    void limitsSizeAndName() {
        assertTrue(valid("a.pdf", "application/pdf", Arrays.copyOf(PDF, SupportPolicy.MAX_BYTES)));
        assertFalse(valid("a.pdf", "application/pdf", Arrays.copyOf(PDF, SupportPolicy.MAX_BYTES + 1)));
        assertFalse(valid("a.pdf", "application/pdf", new byte[0]));
        assertFalse(valid(null, "application/pdf", PDF));
        assertFalse(valid("a".repeat(151), "application/pdf", PDF));
    }

    @Test
    void keepsOnlyTheFileName() {
        assertEquals("recibo.pdf", SupportPolicy.cleanName("C:\\Users\\ana\\recibo.pdf"));
        assertEquals("recibo.pdf", SupportPolicy.cleanName("../../recibo\r\n.pdf"));
        assertNull(SupportPolicy.cleanName("carpeta/ "));
    }
}
