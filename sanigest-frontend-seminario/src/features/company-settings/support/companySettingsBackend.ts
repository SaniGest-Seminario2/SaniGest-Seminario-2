import { bypass, delay, http, HttpResponse } from 'msw'
import { companySettingsSchema, toValidationDetail } from '@/features/company-settings/model/schema'
import type { CompanySettingsBody } from '@/features/company-settings/model/types'
import { apiBaseUrl } from '@/shared/config/env'

/**
 * Backend simulado de configuración de empresa para los tests (MSW en Node), fiel al contrato de
 * docs/api/company-settings.md. Los datos viven en memoria por empresa.
 */

export const MOCK_LATENCY_MS = 400

/** Usuario ficticio que figura como autor de los cambios simulados. */
export const MOCK_UPDATED_BY = '00000000-0000-4000-8000-00000000c0f1'

const store = new Map<number, CompanySettingsBody>()

/**
 * Valores iniciales: el objeto `configuracion` de la maqueta (data/empresa.js), adaptado al contrato. En la maqueta
 * el nombre en facturas es el de la empresa; aquí, el de la empresa activa.
 */
export function initialCompanySettings(companyId: number, companyName = ''): CompanySettingsBody {
  return {
    companyId,
    version: 1,
    general: {
      language: 'es-DO',
      timezone: 'America/Santo_Domingo',
      fiscalYearStartMonth: 1,
      dateFormat: 'DD/MM/YYYY',
      quantityDecimals: 2,
    },
    fiscal: {
      itbisRate: '18.00',
      invoicingMode: 'UNSET',
      enabledReceiptTypes: [],
    },
    finance: {
      openingDate: null,
      openingCash: '0.00',
      openingPettyCash: '0.00',
      openingBank: '0.00',
      openingCardsReceivable: '0.00',
      defaultCreditTermDays: 30,
    },
    inventory: {
      mainWarehouseName: 'Almacén general',
      valuationMethod: 'UNSET',
      lowStockAlert: true,
      blockSalesWithoutStock: true,
    },
    documents: {
      invoiceDisplayName: companyName,
      invoiceFooter: 'Gracias por su compra.',
      quotePrefix: 'COT-',
      receiptPrefix: 'REC-',
      showLogo: true,
      showContact: true,
      emailInvoiceOnIssue: false,
    },
    updatedAt: null,
    updatedBy: null,
  }
}

/** Busca el nombre comercial de la empresa; null si no se pudo. */
export type CompanyNameResolver = (companyId: number, request: Request) => Promise<string | null>

/** En el navegador: pide la empresa al gateway real, sin pasar por el mock (`bypass`). */
const fetchCompanyName: CompanyNameResolver = async (companyId, request) => {
  try {
    const response = await fetch(bypass(new Request(`${apiBaseUrl}/companies/${companyId}`, {
      headers: { Authorization: request.headers.get('Authorization') ?? '' },
    })))
    const body = (await response.json()) as { data?: { name?: unknown } }
    return typeof body.data?.name === 'string' ? body.data.name : null
  } catch {
    return null
  }
}

function current(companyId: number): CompanySettingsBody {
  let settings = store.get(companyId)
  if (!settings) {
    settings = initialCompanySettings(companyId)
    store.set(companyId, settings)
  }
  return settings
}

/** La primera lectura crea la configuración con el nombre de la empresa. */
async function currentOrCreate(companyId: number, request: Request, resolveName: CompanyNameResolver) {
  if (!store.has(companyId)) {
    const name = (await resolveName(companyId, request)) ?? ''
    if (!store.has(companyId)) store.set(companyId, initialCompanySettings(companyId, name))
  }
  return current(companyId)
}

/** Vacía la memoria (entre tests). */
export function resetCompanySettingsMock(): void {
  store.clear()
}

/** Simula que otro usuario guardó: sube la versión para que el próximo PUT reciba 409. */
export function simulateConcurrentSave(companyId: number): CompanySettingsBody {
  const next = { ...current(companyId), version: current(companyId).version + 1, updatedAt: new Date().toISOString() }
  store.set(companyId, next)
  return next
}

const respond = (status: number, success: boolean, message: string, data: unknown) =>
  HttpResponse.json({ success, message, data }, { status })

const settingsUrl = `${apiBaseUrl}/companies/:companyId/settings`

function parseCompanyId(raw: unknown): number | null {
  const id = Number(raw)
  return Number.isInteger(id) && id > 0 ? id : null
}

export function createCompanySettingsHandlers({ latencyMs = MOCK_LATENCY_MS, resolveCompanyName = fetchCompanyName }: {
  latencyMs?: number
  /** Reemplazable en los tests, donde no hay gateway. */
  resolveCompanyName?: CompanyNameResolver
} = {}) {
  return [
    http.get(settingsUrl, async ({ params, request }) => {
      await delay(latencyMs)
      if (!request.headers.get('Authorization')) return respond(401, false, 'No autenticado', null)
      const companyId = parseCompanyId(params.companyId)
      if (companyId === null) return respond(400, false, 'Error de validación', 'companyId: Debe ser un entero positivo')
      return respond(200, true, 'Configuración obtenida', await currentOrCreate(companyId, request, resolveCompanyName))
    }),

    http.put(settingsUrl, async ({ params, request }) => {
      await delay(latencyMs)
      if (!request.headers.get('Authorization')) return respond(401, false, 'No autenticado', null)
      const companyId = parseCompanyId(params.companyId)
      if (companyId === null) return respond(400, false, 'Error de validación', 'companyId: Debe ser un entero positivo')

      let body: unknown
      try {
        body = await request.json()
      } catch {
        return respond(400, false, 'Error de validación', 'body: El cuerpo no es JSON válido')
      }
      const version = (body as { version?: unknown } | null)?.version
      if (typeof version !== 'number' || !Number.isInteger(version) || version < 0) {
        return respond(400, false, 'Error de validación', 'version: Es obligatorio')
      }
      const parsed = companySettingsSchema.safeParse(body)
      if (!parsed.success) {
        return respond(400, false, 'Error de validación', toValidationDetail(parsed.error))
      }

      const stored = await currentOrCreate(companyId, request, resolveCompanyName)
      if (version !== stored.version) {
        return respond(409, false, 'La configuración fue modificada por otro usuario', null)
      }
      const next: CompanySettingsBody = {
        ...parsed.data,
        companyId,
        version: stored.version + 1,
        updatedAt: new Date().toISOString(),
        updatedBy: MOCK_UPDATED_BY,
      }
      store.set(companyId, next)
      return respond(200, true, 'Configuración actualizada', next)
    }),
  ]
}
