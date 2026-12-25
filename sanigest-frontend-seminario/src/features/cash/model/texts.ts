import { formatDateTime } from '@/shared/lib/formatDate'
import { formatMoney } from '@/shared/lib/money'
import { relativeTime } from './sessionTime'
import type { CashSession } from './types'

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
export const OPENING_PROMPT = 'Introduce el fondo inicial y cuántas horas durará el turno.'

export const SESSION_CHANGED = 'El turno cambió; revisa los datos y vuelve a confirmar.'
export const ALREADY_OPEN = 'Ya tienes un turno abierto; se muestra ese turno.'
export const INVOICE_CHANGED = 'La factura o el turno cambiaron; revisa el saldo y vuelve a confirmar.'
export const ALREADY_PAID = 'Esta factura ya fue saldada'
/** Tras un 409 al cobrar, el turno ya no estaba abierto (se cerró en otra pestaña, por ejemplo). */
export const SESSION_NOT_OPEN = 'El turno de caja ya no está abierto.'
/** Tras un 409 al cobrar, el turno sigue abierto pero venció. */
export const SESSION_EXPIRED = 'El turno venció y el cobro no se registró. Haz el arqueo para abrir otro.'
export const EXPIRED_NOTICE = 'Este turno ya no admite cobros. Cuenta el efectivo y haz el arqueo para abrir otro.'
export const COUNT_FIRST = 'El turno venció: haz el arqueo primero'
export const COUNT_LABEL = 'Hacer arqueo'
export const EXTEND_LABEL = 'Extender turno'
export const EXTEND_UNCERTAIN = 'El servidor tardó demasiado en responder. Antes de reintentar, revisa hasta qué hora vence el turno.'
export const SESSION_NOT_FOUND = 'Turno no encontrado'
export const UNCERTAIN = 'No sabemos si se registró: el servidor tardó demasiado en responder. Reintenta: con la misma clave no se duplica.'

/** `"2026-12-23T12:03:00Z"` → `"08:03"` en Santo Domingo. */
const time = new Intl.DateTimeFormat('es-DO', { timeZone: 'America/Santo_Domingo', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })
export const formatTime = (iso: string) => time.format(new Date(iso))

/** Con la fecha: un turno puede seguir abierto desde otro día. */
export function openStatus(s: CashSession, now: number): string {
  const opened = `${s.number} desde el ${formatDateTime(s.openedAt)} · Fondo ${formatMoney(s.openingFloat)}`
  if (!s.expiresAt) return `Caja abierta · ${opened}`
  const time = relativeTime(s.expiresAt, now)
  return s.expired ? `Turno vencido, pendiente de arqueo · ${opened} · Venció ${time}` : `Caja abierta · ${opened} · Vence ${time}`
}
export const expiresSoon = (expiresAt: string, now: number) =>
  `El turno vence ${relativeTime(expiresAt, now)} Después no se podrá cobrar hasta hacer el arqueo.`
export const extended = (expiresAt: string, now: number) => `Turno extendido: vence ${relativeTime(expiresAt, now)}`
export const sessionClosed = (number: string) => `Turno ${number} cerrado`
export const collected = (number: string) => `Cobro ${number} registrado`
export const closingPrompt = (expected: string) => `Efectivo esperado: ${formatMoney(expected)}. Introduce el efectivo contado.`
