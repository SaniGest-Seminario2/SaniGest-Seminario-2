package com.sanigest.notification.mail;

import com.sanigest.notification.dtos.RenderedEmail;
import com.sanigest.notification.dtos.EmailDeliveryResult;

/**
 * Entrega un correo <b>ya renderizado</b> a un servidor SMTP. Abstracción mínima para que el futuro
 * {@code NotificationDeliveryWorker} no dependa del proveedor: cambiarlo no toca la lógica de negocio.
 * <p>
 * Responsabilidades: validar el {@link RenderedEmail} (destinatario, asunto, contenido), construir el mensaje con el
 * remitente configurado, entregarlo y devolver la aceptación del servidor, o lanzar {@link MailDeliveryException} con
 * un motivo controlado ({@link MailDeliveryFailure}).
 * <p>
 * <b>No</b> renderiza plantillas, descifra tokens, genera enlaces, consulta PostgreSQL, abre transacciones, cambia el
 * estado de {@code Notification}, reintenta, ni habla con Kafka, Keycloak, Company Service o User Service.
 * Cada llamada es <b>un</b> intento hacia <b>un</b> destinatario.
 */
public interface EmailSender {

    /**
     * @return la aceptación del mensaje por el servidor SMTP (nunca {@code null})
     * @throws MailDeliveryException si no se envió o si el resultado es desconocido
     *                               ({@link MailDeliveryFailure.Disposition#UNKNOWN})
     */
    EmailDeliveryResult send(RenderedEmail email);
}
