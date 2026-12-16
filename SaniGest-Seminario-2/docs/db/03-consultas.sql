-- SaniGest - Consultas para verificar los datos de prueba
\c sanigest_user
SELECT id, first_name, last_name, email, status FROM users;

\c sanigest_company
SELECT id, name, tax_id, company_type, province, municipality FROM companies;
SELECT m.role, m.status, m.user_id, c.name AS empresa
FROM company_memberships m JOIN companies c ON c.id = m.company_id;
SELECT email, role, status, expires_at::date AS vence FROM company_invitations;

\c sanigest_customer
SELECT full_name, customer_type, tax_id, fiscal_receipt_type, payment_term, category FROM customers;
