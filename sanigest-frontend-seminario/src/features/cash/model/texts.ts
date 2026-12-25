import { formatDateTime } from '@/shared/lib/formatDate'
import { formatMoney } from '@/shared/lib/money'

export const CASH_TITLE = 'Caja y cobros'
export const CASH_DESCRIPTION = 'Consulta facturas y prepara cobros de clientes.'
export const SESSIONS_TITLE = 'Historial de turnos'
export const MOCK_BADGE = 'Datos de prueba'
export const OPEN_LABEL = 'Abrir caja'
export const CLOSE_LABEL = 'Arqueo y cierre'
export const CLOSED_STATUS = 'Caja cerrada'
export const OPEN_FIRST = 'Abre la caja primero'
export const SEARCH_PLACEHOLDER = 'Buscar factura o cliente'
export const NO_PENDING = 'Sin facturas pendientes'
export const NO_PENDING_RESULTS = 'No hay facturas pendientes que coincidan'
export const NO_COLLECTIONS = 'Aún no hay cobros en este turno'
export const OPENING_PROMPT = 'Introduce el fondo inicial del turno.'

export const SESSION_CHANGED = 'El turno cambió; revisa los datos y vuelve a confirmar.'
export const ALREADY_OPEN = 'Ya tienes un turno abierto; se muestra ese turno.'
export const INVOICE_CHANGED = 'La factura o el turno cambiaron; revisa el saldo y vuelve a confirmar.'
export const ALREADY_PAID = 'Esta factura ya fue saldada'
/** Tras un 409 al cobrar, el turno ya no estaba abierto (se cerró en otra pestaña, por ejemplo). */
export const SESSION_NOT_OPEN = 'El turno de caja ya no está abierto.'
export const SESSION_NOT_FOUND = 'Turno no encontrado'
export const UNCERTAIN = 'No sabemos si se registró: el servidor tardó demasiado en responder. Reintenta: con la misma clave no se duplica.'

/** `"2026-12-23T12:03:00Z"` → `"08:03"` en Santo Domingo. */
const time = new Intl.DateTimeFormat('es-DO', { timeZone: 'America/Santo_Domingo', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })
export const formatTime = (iso: string) => time.format(new Date(iso))

/** Con la fecha: un turno puede seguir abierto desde otro día. */
export const openStatus = (number: string, openedAt: string, openingFloat: string) =>
  `Caja abierta · ${number} desde el ${formatDateTime(openedAt)} · Fondo ${formatMoney(openingFloat)}`
export const collected = (number: string) => `Cobro ${number} registrado`
export const closingPrompt = (expected: string) => `Efectivo esperado: ${formatMoney(expected)}. Introduce el efectivo contado.`
