-- SaniGest - Datos de prueba
\c sanigest_user
INSERT INTO users (id, identity_issuer, identity_subject, first_name, last_name, email,
                   phone, email_verified, status, created_at, updated_at)
VALUES
  ('11111111-1111-1111-1111-111111111111', 'http://localhost:8080/realms/sanigest',
   'kc-sub-0001', 'María', 'Rodríguez', 'maria.rodriguez@ejemplo.com',
   '809-555-0101', TRUE, 'ACTIVE', now(), now()),
  ('22222222-2222-2222-2222-222222222222', 'http://localhost:8080/realms/sanigest',
   'kc-sub-0002', 'Carlos', 'Peña', 'carlos.pena@ejemplo.com',
   '829-555-0202', TRUE, 'ACTIVE', now(), now());

\c sanigest_company
INSERT INTO companies (name, legal_name, tax_id, company_type, economic_activity, email,
                       province, municipality, currency, address, owner_id, created_at, updated_at)
VALUES ('Ferretería El Progreso', 'Ferretería El Progreso SRL', '131234567',
        'PERSONA_JURIDICA', 'COMERCIO', 'info@elprogreso.com.do',
        'Santo Domingo', 'Santo Domingo Este', 'DOP', 'Av. San Vicente de Paúl #45',
        '11111111-1111-1111-1111-111111111111', now(), now());

INSERT INTO company_memberships (id, company_id, user_id, role, status, created_at, updated_at)
VALUES
  ('aaaaaaaa-0000-0000-0000-000000000001', 1, '11111111-1111-1111-1111-111111111111', 'OWNER',   'ACTIVE', now(), now()),
  ('aaaaaaaa-0000-0000-0000-000000000002', 1, '22222222-2222-2222-2222-222222222222', 'CASHIER', 'ACTIVE', now(), now());

INSERT INTO company_invitations (id, company_id, email, role, token_hash, status, invited_by,
                                 expires_at, resend_count, created_at, updated_at, version)
VALUES ('bbbbbbbb-0000-0000-0000-000000000001', 1, 'ana.gomez@ejemplo.com', 'BILLER',
        repeat('a1', 32), 'PENDING', '11111111-1111-1111-1111-111111111111',
        now() + interval '48 hours', 0, now(), now(), 0);

\c sanigest_customer
INSERT INTO customers (id, company_id, customer_type, full_name, tax_id, primary_phone, email,
                       province, municipality, country, fiscal_receipt_type, payment_term,
                       category, status, created_by, created_at, updated_at, version)
VALUES
  ('cccccccc-0000-0000-0000-000000000001', 1, 'LEGAL_ENTITY', 'Constructora Bávaro SRL',
   '101234567', '809-555-0303', 'compras@cbavaro.com.do', 'La Altagracia', 'Higüey',
   'República Dominicana', 'TAX_CREDIT', 'CREDIT', 'CORPORATE', 'ACTIVE',
   '11111111-1111-1111-1111-111111111111', now(), now(), 0),
  ('cccccccc-0000-0000-0000-000000000002', 1, 'INDIVIDUAL', 'Juan Pérez',
   '00112345678', '849-555-0404', NULL, 'Santiago', 'Santiago de los Caballeros',
   'República Dominicana', 'FINAL_CONSUMER', 'CASH', 'REGULAR', 'ACTIVE',
   '22222222-2222-2222-2222-222222222222', now(), now(), 0);
