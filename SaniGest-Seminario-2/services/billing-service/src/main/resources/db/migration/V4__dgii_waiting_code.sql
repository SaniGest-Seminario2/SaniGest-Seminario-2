-- The notice that the DGII does not answer was stored as a sentence in Spanish: it becomes a code. What the DGII writes
-- stays as it is.
UPDATE electronic_invoices SET message = 'NOT_RESPONDING' WHERE message = 'La DGII no responde. Se reintenta automáticamente';
UPDATE ncf_voids SET message = 'NOT_RESPONDING' WHERE message = 'La DGII no responde. Se reintenta automáticamente';
