import { delay, http } from 'msw'
import { priceListItemKey } from '@/services/products/priceLists'
import { apiBaseUrl } from '@/shared/config/env'
import { translator } from '@/shared/i18n'
import { divideHalfUp, fromCents, signedCents, toCents } from '@/shared/lib/decimal'
import { OWN_UNIT_FACTOR, toOwnUnit } from '@/services/products/units'
import { compareQuantities } from '@/shared/lib/quantity'
import type { CustomerPrice, InvoiceLineInput } from '@/types/invoices'
import type { ImportedPrice, PriceList, PriceListInput, PriceListItem, PriceListSummary } from '@/types/priceLists'
import { findMockCustomer } from './customers'
import { companyOf, maskedConflict, normalizeText, NOT_FOUND, respondWith } from './mockSupport'
import { findMockMainCategory } from './productCategories'
import { findMockProduct, findMockProductBySku, findMockUnit } from './products'

/** Simulated price lists, with the server's rules and error codes, and the prices they give in the documents. Each company starts without any. */

const server = translator('server')
type StoredList = Omit<PriceList, 'customerCount'>

const lists = new Map<number, StoredList[]>()
/** List of each customer, by company and customer. */
const assigned = new Map<string, string>()

const listsOf = (companyId: number) => lists.get(companyId) ?? []
const assignmentKey = (companyId: number, customerId: string) => `${companyId}:${customerId}`

/** Empties the memory (between tests). */
export function resetPriceListsMock(): void {
  lists.clear()
  assigned.clear()
}

const toItem = (companyId: number, input: PriceListInput['items'][number]): PriceListItem => {
  const product = input.productId ? findMockProduct(companyId, input.productId) : null
  return {
    productId: input.productId ?? null, productName: product?.name ?? null, productSku: product?.sku ?? null, categoryId: input.categoryId ?? null,
    fixedPrice: input.fixedPrice ?? null, percent: input.percent ?? null, minQuantity: input.minQuantity ?? null,
  }
}

/** Stores a list (tests, and the creation). */
export function addMockPriceList(companyId: number, input: PriceListInput): PriceList {
  const created: StoredList = {
    id: crypto.randomUUID(), companyId, name: input.name, active: input.active, validFrom: input.validFrom ?? null, validTo: input.validTo ?? null,
    customerCategories: [...input.customerCategories], items: input.items.map((item) => toItem(companyId, item)), version: 0,
  }
  lists.set(companyId, [...listsOf(companyId), created])
  return toDetail(created)
}

export function assignMockPriceList(companyId: number, customerId: string, priceListId: string | null): void {
  if (priceListId) assigned.set(assignmentKey(companyId, customerId), priceListId)
  else assigned.delete(assignmentKey(companyId, customerId))
}

const toDetail = (list: StoredList): PriceList => ({
  ...list, customerCount: [...assigned].filter(([key, id]) => id === list.id && key.startsWith(`${list.companyId}:`)).length,
})
const toSummary = (list: StoredList): PriceListSummary => {
  const { id, name, active, validFrom, validTo, customerCategories, items, customerCount } = toDetail(list)
  return { id, name, active, validFrom, validTo, customerCategories, itemCount: items.length, customerCount }
}

type PricedDocument = { customerId: string; date: string; lines: readonly { productId: string; unit?: string; quantity: string }[] }

/** Of the own unit of each item. Like `SalePricePolicy`: the customer's list, then the one of their category; inside, what is closest to the item and its largest minimum. */
export function findMockListPrices(companyId: number, { customerId, date, lines }: PricedDocument): CustomerPrice[] {
  const category = findMockCustomer(companyId, customerId)?.category
  const own = listsOf(companyId).find((list) => list.id === assigned.get(assignmentKey(companyId, customerId)))
  const ofCategory = listsOf(companyId).find((list) => category !== undefined && list.customerCategories.includes(category))
  const valid = [own, ofCategory].filter((list) => list !== undefined).filter((list) =>
    list.active && (!list.validFrom || date >= list.validFrom) && (!list.validTo || date <= list.validTo))
  return lines.flatMap(({ productId, unit, quantity: inUnit }) => {
    const quantity = toOwnUnit(inUnit, findMockUnit(companyId, productId, unit, 'forSale')?.unitFactor ?? OWN_UNIT_FACTOR)
    const product = findMockProduct(companyId, productId)
    if (!product) return []
    const main = product.categoryId ? findMockMainCategory(companyId, product.categoryId) : null
    const targets = [productId, product.parentId, product.categoryId, main]
    const distance = (item: PriceListItem) => targets.indexOf(item.productId ?? item.categoryId)
    for (const list of valid) {
      const [item] = list.items.filter((candidate) => distance(candidate) >= 0 && compareQuantities(candidate.minQuantity ?? '0', quantity) <= 0)
        .sort((left, right) => distance(left) - distance(right) || compareQuantities(right.minQuantity ?? '0', left.minQuantity ?? '0'))
      if (item) return [{ productId, unitPrice: priceOf(product.price, item), priceListId: list.id, priceListName: list.name }]
    }
    return []
  })
}

const priceOf = (base: string, { fixedPrice, percent }: PriceListItem) =>
  fixedPrice ?? fromCents(divideHalfUp(toCents(base) * (10_000n + signedCents(percent ?? '0.00')), 10_000n))

/** The price of the lists or the catalog, for the unit of the line, unless another one was set by hand. */
export function pricedLine({ manualPrice, ...line }: InvoiceLineInput, normalPrice: string | undefined): InvoiceLineInput {
  return manualPrice && line.unitPrice !== normalPrice ? { ...line, manualPrice } : { ...line, unitPrice: normalPrice ?? line.unitPrice }
}

function problemsOf(companyId: number, body: PriceListInput, currentId?: string): string[] {
  const others = listsOf(companyId).filter(({ id }) => id !== currentId)
  const keys = body.items.map((item) => priceListItemKey(toItem(companyId, item)))
  return [
    ...(others.some(({ name }) => normalizeText(name) === normalizeText(body.name)) ? [`name: ${server('priceListNameTaken')}`] : []),
    ...body.customerCategories.flatMap((category, index) => (others.some((list) => list.customerCategories.includes(category))
      ? [`customerCategories[${index}]: ${server('priceListCategoryTaken')}`] : [])),
    ...keys.flatMap((key, index) => (keys.indexOf(key) < index ? [`items[${index}].minQuantity: ${server('priceListItemRepeated')}`] : [])),
  ]
}

const invalidResponse = (errors: readonly string[]) => respondWith(400, false, 'Error de validación', errors.join('; '))

export function createPriceListsHandlers(latencyMs: number) {
  const path = `${apiBaseUrl}/companies/:companyId/price-lists`
  return [
    http.get(path, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const customerId = new URL(request.url).searchParams.get('customerId')
      const found = listsOf(companyId).filter(({ id }) => customerId === null || assigned.get(assignmentKey(companyId, customerId)) === id)
      return respondWith(200, true, 'Listas de precios obtenidas', found.map(toSummary))
    }),
    http.post(path, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const body = await request.json() as PriceListInput
      const errors = problemsOf(companyId, body)
      return errors.length > 0 ? invalidResponse(errors) : respondWith(201, true, 'Lista de precios registrada', addMockPriceList(companyId, body))
    }),
    http.get(`${path}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const list = listsOf(companyId).find(({ id }) => id === params.id)
      return list ? respondWith(200, true, 'Lista de precios obtenida', toDetail(list)) : respondWith(404, false, NOT_FOUND, null)
    }),
    http.put(`${path}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const body = await request.json() as PriceListInput & { version: number }
      const current = listsOf(companyId).find(({ id }) => id === params.id)
      if (!current) return respondWith(404, false, NOT_FOUND, null)
      if (body.version !== current.version) return maskedConflict()
      const errors = problemsOf(companyId, body, current.id)
      if (errors.length > 0) return invalidResponse(errors)
      const updated: StoredList = {
        ...current, name: body.name, active: body.active, validFrom: body.validFrom ?? null, validTo: body.validTo ?? null,
        customerCategories: [...body.customerCategories], items: body.items.map((item) => toItem(companyId, item)), version: current.version + 1,
      }
      lists.set(companyId, listsOf(companyId).map((list) => (list === current ? updated : list)))
      return respondWith(200, true, 'Lista de precios actualizada', toDetail(updated))
    }),
    http.post(`${path}/:id/import`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const { rows, validateOnly } = await request.json() as { rows: ImportedPrice[]; validateOnly?: boolean }
      const current = listsOf(companyId).find(({ id }) => id === params.id)
      if (!current) return respondWith(404, false, NOT_FOUND, null)
      const errors = rows.flatMap(({ sku }, index) => (sku && !findMockProductBySku(companyId, sku) ? [`rows[${index}].sku: ${server('productNotFound')}`] : []))
      if (errors.length > 0) return invalidResponse(errors)
      const items = new Map(current.items.map((item) => [priceListItemKey(item), item]))
      const existingRows: number[] = []
      rows.forEach(({ sku, ...row }, index) => {
        const item = toItem(companyId, { ...row, productId: sku && findMockProductBySku(companyId, sku) })
        const previous = items.get(priceListItemKey(item))
        if (previous?.fixedPrice === item.fixedPrice && previous.percent === item.percent) existingRows.push(index)
        else items.set(priceListItemKey(item), item)
      })
      if (!validateOnly) {
        const updated = { ...current, items: [...items.values()], version: current.version + 1 }
        lists.set(companyId, listsOf(companyId).map((list) => (list === current ? updated : list)))
      }
      return respondWith(200, true, validateOnly ? 'Archivo comprobado' : 'Importación completada', { newCount: rows.length - existingRows.length, existingRows })
    }),
    http.put(`${apiBaseUrl}/companies/:companyId/customers/:customerId/price-list`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const { priceListId } = await request.json() as { priceListId: string | null }
      if (priceListId && !listsOf(companyId).some(({ id }) => id === priceListId)) return invalidResponse([`priceListId: ${server('priceListNotFound')}`])
      assignMockPriceList(companyId, String(params.customerId), priceListId)
      return respondWith(200, true, 'Lista de precios asignada', null)
    }),
  ]
}
