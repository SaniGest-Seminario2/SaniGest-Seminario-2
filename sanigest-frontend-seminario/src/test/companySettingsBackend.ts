import { bypass, delay, http, HttpResponse } from 'msw'
import { companySettingsSchema, toValidationDetail } from '@/schemas/companySettings'
import type { CompanySettingsBody } from '@/types/companySettings'
import { apiBaseUrl } from '@/shared/config/env'

/**
 * Simulated company settings backend for the tests (MSW in Node), faithful to the contract of
 * docs/api/company-settings.md. The data lives in memory per company.
 */

export const MOCK_LATENCY_MS = 400

/** Dummy user that appears as the author of the simulated changes. */
export const MOCK_UPDATED_BY = '00000000-0000-4000-8000-00000000c0f1'

const store = new Map<number, CompanySettingsBody>()

/**
 * Initial values: the mockup's `configuracion` object (data/empresa.js), adapted to the contract. In the mockup the
 * name on invoices is the company's; here, the active company's.
 */
export function initialCompanySettings(companyId: number, companyName = ''): CompanySettingsBody {
  return {
    companyId,
    version: 1,
    general: {
      language: 'es-DO',
      timezone: 'America/Santo_Domingo',
      fiscalYearStartMonth: 1,
      quantityDecimals: 2,
    },
    fiscal: {
      itbisRate: '18.00',
      invoicingMode: 'UNSET',
      enabledReceiptTypes: [],
    },
    finance: {
      defaultCreditTermDays: 30,
    },
    inventory: {
      lowStockAlert: true,
      allowNegativeStock: false,
      expiryAlertDays: [30, 15, 7],
    },
    documents: {
      invoiceDisplayName: companyName,
      invoiceFooter: 'Gracias por su compra.',
      quotePrefix: 'COT-',
      receiptPrefix: 'REC-',
      showContact: true,
      emailInvoiceOnIssue: false,
    },
    updatedAt: null,
    updatedBy: null,
  }
}

/** Looks up the company's trade name; null if it could not. */
export type CompanyNameResolver = (companyId: number, request: Request) => Promise<string | null>

/** In the browser: it requests the company from the real gateway, without going through the mock (`bypass`). */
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

function currentSettings(companyId: number): CompanySettingsBody {
  let settings = store.get(companyId)
  if (!settings) {
    settings = initialCompanySettings(companyId)
    store.set(companyId, settings)
  }
  return settings
}

/** The first read creates the settings with the company's name. */
async function currentOrCreate(companyId: number, request: Request, resolveName: CompanyNameResolver) {
  if (!store.has(companyId)) {
    const name = (await resolveName(companyId, request)) ?? ''
    if (!store.has(companyId)) store.set(companyId, initialCompanySettings(companyId, name))
  }
  return currentSettings(companyId)
}

/** Empties the memory (between tests). */
export function resetCompanySettingsMock(): void {
  store.clear()
}

/** Simulates that another user saved: it raises the version so that the next PUT gets a 409. */
export function simulateConcurrentSave(companyId: number): CompanySettingsBody {
  const next = { ...currentSettings(companyId), version: currentSettings(companyId).version + 1, updatedAt: new Date().toISOString() }
  store.set(companyId, next)
  return next
}

const buildResponse = (status: number, success: boolean, message: string, data: unknown) =>
  HttpResponse.json({ success, message, data }, { status })

const settingsUrl = `${apiBaseUrl}/companies/:companyId/settings`

function parseCompanyId(raw: unknown): number | null {
  const id = Number(raw)
  return Number.isInteger(id) && id > 0 ? id : null
}

export function createCompanySettingsHandlers({ latencyMs = MOCK_LATENCY_MS, resolveCompanyName = fetchCompanyName }: {
  latencyMs?: number
  /** Replaceable in the tests, where there is no gateway. */
  resolveCompanyName?: CompanyNameResolver
} = {}) {
  return [
    http.get(settingsUrl, async ({ params, request }) => {
      await delay(latencyMs)
      if (!request.headers.get('Authorization')) return buildResponse(401, false, 'No autenticado', null)
      const companyId = parseCompanyId(params.companyId)
      if (companyId === null) return buildResponse(400, false, 'Error de validación', 'companyId: Debe ser un entero positivo')
      return buildResponse(200, true, 'Configuración obtenida', await currentOrCreate(companyId, request, resolveCompanyName))
    }),

    http.put(settingsUrl, async ({ params, request }) => {
      await delay(latencyMs)
      if (!request.headers.get('Authorization')) return buildResponse(401, false, 'No autenticado', null)
      const companyId = parseCompanyId(params.companyId)
      if (companyId === null) return buildResponse(400, false, 'Error de validación', 'companyId: Debe ser un entero positivo')

      let body: unknown
      try {
        body = await request.json()
      } catch {
        return buildResponse(400, false, 'Error de validación', 'body: El cuerpo no es JSON válido')
      }
      const version = (body as { version?: unknown } | null)?.version
      if (typeof version !== 'number' || !Number.isInteger(version) || version < 0) {
        return buildResponse(400, false, 'Error de validación', 'version: Es obligatorio')
      }
      const parsed = companySettingsSchema.safeParse(body)
      if (!parsed.success) {
        return buildResponse(400, false, 'Error de validación', toValidationDetail(parsed.error))
      }

      const stored = await currentOrCreate(companyId, request, resolveCompanyName)
      if (version !== stored.version) {
        return buildResponse(409, false, 'La configuración fue modificada por otro usuario', null)
      }
      const next: CompanySettingsBody = {
        ...parsed.data,
        companyId,
        version: stored.version + 1,
        updatedAt: new Date().toISOString(),
        updatedBy: MOCK_UPDATED_BY,
      }
      store.set(companyId, next)
      return buildResponse(200, true, 'Configuración actualizada', next)
    }),
  ]
}
