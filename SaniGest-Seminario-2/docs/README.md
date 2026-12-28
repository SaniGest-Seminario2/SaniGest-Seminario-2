# Documentación del backend

Leer el documento del área antes de modificarla.

## Entorno local
- [docker.md](docker.md) — Docker Compose: variables, contenedores, comandos y problemas frecuentes.
- [ci.md](ci.md) — GitHub Actions: qué ejecuta cada workflow y cómo ampliarlos.

## Arquitectura y seguridad
- [auth-architecture.md](auth-architecture.md) — Keycloak, JWT e identidad interna.
- [auth-workflows-status.md](auth-workflows-status.md) — Estado de los flujos de autenticación.
- [user-profile.md](user-profile.md) — Perfil del usuario: qué se edita en SaniGest y qué en Keycloak.
- [service-to-service-auth.md](service-to-service-auth.md) — Autenticación entre servicios.
- [grpc-tls.md](grpc-tls.md) — TLS en los canales gRPC.
- [company-rbac.md](company-rbac.md) — Roles y permisos por empresa.
- [adr/](adr/) — Decisiones de arquitectura ([0001: descubrimiento gRPC por DNS](adr/0001-grpc-service-discovery-dns.md)).

## Empresas e invitaciones
- [company-invitations.md](company-invitations.md) — Diseño de invitaciones.
- [company-invitation-api.md](company-invitation-api.md) — API para crear invitaciones.
- [company-invitation-accept-api.md](company-invitation-accept-api.md) — API para aceptarlas.
- [company-membership-management.md](company-membership-management.md) — Gestión de membresías.

- [subscriptions.md](subscriptions.md) — Suscripción de cada empresa: prueba, pagos, renovación y solo lectura.
- [platform-panel.md](platform-panel.md) — Panel de plataforma: acceso de los dueños de SaniGest, consultas y registro.

## Eventos (Kafka)
- [company-outbox.md](company-outbox.md) — Outbox transaccional.
- [company-outbox-publisher.md](company-outbox-publisher.md) — Publicador del outbox.
- [stock-movements.md](stock-movements.md) — Movimientos de stock por Kafka (Billing/Purchasing → Catalog) y `libraries/outbox`.
- [invoice-email.md](invoice-email.md) — Correo de factura emitida al cliente (opción por empresa, Billing → Notification por Kafka).
- [collection-reminder-email.md](collection-reminder-email.md) — Correo de recordatorio de cobro, enviado a mano desde la cuenta.
- [bank-reconciliation.md](bank-reconciliation.md) — Conciliación bancaria: importar el estado de cuenta y cruzarlo con ingresos y egresos.
- [notification-inbox.md](notification-inbox.md) — Inbox idempotente.

## Notificaciones
- [notification-service.md](notification-service.md) — Visión general.
- [notification-delivery-worker.md](notification-delivery-worker.md) — Worker de entrega.
- [notification-email-delivery.md](notification-email-delivery.md) — Envío SMTP.
- [notification-email-rendering.md](notification-email-rendering.md) — Plantillas de correo ([previews/](previews/)).
- [notification-invitation-decryption.md](notification-invitation-decryption.md) — Descifrado del token de invitación.

## Clientes
- [customer-api.md](customer-api.md) — API de clientes.

## Compras
- [supplier-api.md](supplier-api.md) — API de proveedores (purchasing-service).
- [purchase-api.md](purchase-api.md) — API de compras, gastos y activos (purchasing-service).
- [supplier-note-api.md](supplier-note-api.md) — Notas de crédito y débito que envían los proveedores (purchasing-service).
- [invoice-api.md](invoice-api.md) — API de facturas (billing-service) y listado/ficha de clientes.
- [credit-note-api.md](credit-note-api.md) — Notas de crédito: corregir o anular una factura emitida (billing-service).
- [electronic-invoicing.md](electronic-invoicing.md) — Facturación electrónica: e-NCF, rangos, envío a la DGII y simulador.
- [received-invoice-api.md](received-invoice-api.md) — Facturas electrónicas que envían los proveedores: respuesta y registro de la compra.
- [receivable-api.md](receivable-api.md) — Cuentas por cobrar y cobros (billing-service).
- [quote-api.md](quote-api.md) — Cotizaciones y su conversión en factura (billing-service).
- [recurring-invoice-api.md](recurring-invoice-api.md) — Facturas recurrentes y la creación de sus borradores (billing-service).
- [sale-api.md](sale-api.md) — Ventas: consulta de facturas emitidas (billing-service).
- [cash-api.md](cash-api.md) — Caja: turnos, cobros en caja, arqueo y cierre (billing-service).
- [movement-api.md](movement-api.md) — Ingresos y egresos: cobros, pagos y movimientos manuales (billing-service).
- [month-close.md](month-close.md) — Cierre de mes: qué se bloquea, quién cierra y quién reabre (company-service, billing y purchasing).
- [tax-filings.md](tax-filings.md) — Declaraciones marcadas como presentadas a la DGII y la pantalla "Mis clientes" del contador (company-service).
- [report-api.md](report-api.md) — Reportes financieros: estado de resultados y flujo de efectivo (gateway, analytics y billing).
- [assistant-api.md](assistant-api.md) — Asistente: preguntas sobre los datos de la empresa según el rol (assistant-service).
- [payable-api.md](payable-api.md) — Cuentas por pagar y pagos a proveedores (purchasing-service).
- [withholdings.md](withholdings.md) — Retenciones de ITBIS e ISR: a proveedores y de clientes, tasas y reglas (purchasing y billing).
- [tax-report-606.md](tax-report-606.md) — Formato 606 de la DGII: qué registros lleva, archivo TXT y resumen de lo retenido (purchasing).
- [tax-report-607-608.md](tax-report-607-608.md) — Formatos 607 (ventas) y 608 (anulados) de la DGII: qué registros llevan y sus archivos TXT (billing).
- [tax-report-it1.md](tax-report-it1.md) — Borrador del IT-1 (ITBIS del mes): de dónde sale cada casilla (billing, purchasing y frontend).

## Catálogo
- [product-api.md](product-api.md) — API de productos y servicios (catalog-service).

## Pruebas manuales
- [manual-de-usuario.pdf](manual-de-usuario.pdf) — Cómo usar SaniGest desde cero: qué configurar, en qué orden y para qué sirve cada campo. Se genera desde [manual-de-usuario/](manual-de-usuario/manual.md).
- [manual-de-pruebas.md](manual-de-pruebas.md) — Una empresa desde cero, paso a paso: qué hacer y qué debe verse en cada módulo y rol.
- [postman.md](postman.md) y [SaniGest.postman_collection.json](SaniGest.postman_collection.json).
