/** Contrato: docs/subscriptions.md del backend. */
export type PlanCode = 'BASIC' | 'PRO'
export type SubscriptionStatus = 'TRIAL' | 'ACTIVE' | 'PAST_DUE' | 'READ_ONLY' | 'CANCELED' | 'SUSPENDED'

export type PlanBody = {
  code: PlanCode
  price: string
  maxUsers: number
  maxInvoicesPerMonth: number
  assistantQuestionsPerMonth: number
}

export type SubscriptionPaymentBody = {
  id: string
  plan: PlanCode
  amount: string
  currency: string
  approved: boolean
  declineReason: string | null
  createdAt: string
}

export type SubscriptionBody = {
  companyId: number
  plan: PlanCode
  nextPlan: PlanCode
  status: SubscriptionStatus
  periodEnd: string
  graceUntil: string
  autoRenew: boolean
  card: { brand: string; last4: string } | null
  /** Sin pasarela configurada nadie puede pagar, y el backend no bloquea a nadie. */
  paymentsAvailable: boolean
  currency: string
  plans: PlanBody[]
  payments: SubscriptionPaymentBody[]
  /** Consumo del plan: miembros activos y preguntas al asistente en el mes. */
  activeUsers: number
  assistantQuestionsUsed: number
  /** Lo que cuesta pasar a Pro ahora; `null` si no se puede. */
  upgradePrice: string | null
  /** Pro por cortesía de SaniGest: no vence ni se cobra. */
  complimentary: boolean
  /** Por qué la suspendió SaniGest; `null` si no está suspendida. */
  suspensionReason: string | null
}

export type CheckoutBody = {
  checkoutId: string
  plan: PlanCode
  amount: string
  currency: string
  provider: string
  expiresAt: string
  /** Cobra solo la diferencia por lo que queda del periodo. */
  upgrade: boolean
}

export type ConfirmationBody = { approved: boolean; declineReason: string | null; subscription: SubscriptionBody }

const DAY_MS = 86_400_000

/** Días de prueba que quedan; uno empezado cuenta entero. */
export const trialDaysLeft = (subscription: Pick<SubscriptionBody, 'periodEnd'>, now: number) =>
  Math.max(0, Math.ceil((Date.parse(subscription.periodEnd) - now) / DAY_MS))

export const PLAN_LABELS: Readonly<Record<PlanCode, string>> = { BASIC: 'Básico', PRO: 'Pro' }

/** Lo que tienen los dos planes: el Básico opera el negocio completo. */
export const IN_BOTH_PLANS = 'ventas, facturas con NCF, facturación electrónica, caja, inventario, compras, cobros, pagos, dashboard, roles y exportar a CSV'

export const PLAN_EXTRAS: Readonly<Record<PlanCode, readonly string[]>> = {
  BASIC: ['Todo lo necesario para operar el negocio'],
  PRO: [
    'Proyección de ventas del mes',
    'Alertas: caídas de ventas y clientes que dejaron de comprar',
    'Factura por correo al cliente al emitirla',
    'Recordatorios de cobro por correo',
    'Conciliación bancaria con el estado de cuenta de tu banco',
  ],
}

export const STATUS_LABELS: Readonly<Record<SubscriptionStatus, string>> = {
  TRIAL: 'Prueba gratis',
  ACTIVE: 'Activa',
  PAST_DUE: 'Pago pendiente',
  READ_ONLY: 'Solo lectura',
  CANCELED: 'Cancelada',
  SUSPENDED: 'Suspendida',
}

/** No se arregla pagando: la reactiva SaniGest. */
export const suspendedText = ({ suspensionReason }: Pick<SubscriptionBody, 'suspensionReason'>) =>
  `${suspensionReason ? `Motivo: ${suspensionReason.replace(/\.$/, '')}. ` : ''}Puedes consultar y exportar los datos, pero no registrar nada nuevo ni pagar.`
