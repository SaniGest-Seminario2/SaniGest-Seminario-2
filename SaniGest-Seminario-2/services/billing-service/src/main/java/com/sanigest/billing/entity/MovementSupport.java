package com.sanigest.billing.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * Documento de soporte de un {@link ManualMovement}: uno por movimiento, reemplazable mientras no esté anulado. El
 * contenido solo se lee al descargarlo; sus datos se muestran a través de {@link Movement}.
 */
@Entity
@Table(name = "movement_supports")
public class MovementSupport {

    @Id
    @Column(name = "movement_id")
    private UUID movementId;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    @Column(name = "file_name", nullable = false, length = 150)
    private String fileName;

    @Column(name = "content_type", nullable = false, length = 50)
    private String contentType;

    @Column(nullable = false)
    private int size;

    @Column(nullable = false, columnDefinition = "bytea")
    private byte[] content;

    @Column(name = "uploaded_by", nullable = false)
    private UUID uploadedBy;

    @Column(name = "uploaded_by_name", nullable = false, length = 200)
    private String uploadedByName;

    @Column(name = "uploaded_at", nullable = false)
    private Instant uploadedAt;

    protected MovementSupport() {}

    public static MovementSupport of(ManualMovement movement) {
        var support = new MovementSupport();
        support.movementId = movement.getId();
        support.companyId = movement.getCompanyId();
        return support;
    }

    /** Archivo ya validado por {@code SupportPolicy}. */
    public void replace(String fileName, String contentType, byte[] content, UUID actorId, String actorName, Instant now) {
        this.fileName = Objects.requireNonNull(fileName, "fileName");
        this.contentType = Objects.requireNonNull(contentType, "contentType");
        this.content = Objects.requireNonNull(content, "content");
        this.size = content.length;
        this.uploadedBy = Objects.requireNonNull(actorId, "actorId");
        this.uploadedByName = Objects.requireNonNull(actorName, "actorName");
        this.uploadedAt = now.truncatedTo(ChronoUnit.MICROS);
    }

    public String getFileName() { return fileName; }
    public String getContentType() { return contentType; }
    public byte[] getContent() { return content; }

    /** Sin el nombre del archivo ni su contenido. */
    @Override
    public String toString() {
        return "MovementSupport[movementId=" + movementId + ", size=" + size + "]";
    }
}
