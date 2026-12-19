/**
 * Permisos que usa el frontend (los nombres coinciden con `CompanyPermission` de Company Service). Tiparlos evita que
 * un error de escritura oculte una pantalla para siempre sin que nadie lo note: `usePermission('MEMBER_READ')` no
 * compila. Agregar aquí solo los que alguna pantalla consulte.
 */
export const PERMISSIONS = [
  'COMPANY_READ',
  'COMPANY_OWNERSHIP_TRANSFER',
  'COMPANY_SETTINGS_READ',
  'COMPANY_SETTINGS_UPDATE',
  'MEMBERS_READ',
  'MEMBERS_UPDATE_ROLE',
  'MEMBERS_UPDATE_STATUS',
  'MEMBERS_REMOVE',
  'MEMBERS_INVITE',
  'INVITATIONS_READ',
  'INVITATIONS_REVOKE',
  'INVITATIONS_RESEND',
  'CUSTOMERS_READ',
  'CUSTOMERS_CREATE',
  'CUSTOMERS_UPDATE',
  'SUPPLIERS_READ',
  'SUPPLIERS_CREATE',
  'SUPPLIERS_UPDATE',
  'PRODUCTS_READ',
  'PRODUCTS_CREATE',
  'PRODUCTS_UPDATE',
] as const

export type Permission = (typeof PERMISSIONS)[number]
