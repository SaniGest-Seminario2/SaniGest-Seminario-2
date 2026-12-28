import { useState } from 'react'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/shared/api'
import { ListPanel } from '@/shared/components/ListPanel'
import { UnsavedChangesDialog } from '@/shared/components/UnsavedChangesDialog'
import { useIdempotencyKey } from '@/shared/hooks/useIdempotencyKey'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { formatQuantity, formatSignedQuantity, normalizeQuantity } from '@/shared/lib/quantity'
import { Actions, Alert, BackLink, Button, DataTable, PageHeader, Panel, TextAreaField, type Column } from '@/shared/ui'
import { useAdjustStockMutation, useGetProductsQuery } from './api/productsApi'
import {
  ADJUSTMENT_MAX_LINES, ADJUSTMENT_NOTES_MAX, countedProblem, stockDifference, type AdjustStockRequest,
} from './model/adjustments'
import { STOCK_STATUS_LABELS, STOCK_STATUSES, type ProductListItem, type StockStatus } from './model/types'
import { useQuantityDecimals } from './model/useQuantityDecimals'
import { ProductsGuard } from './ProductsGuard'
import styles from './StockAdjustments.module.css'

const PAGE_SIZE = 50
const UNCERTAIN = 'No sabemos si el conteo se registró: la conexión tardó demasiado. Vuelve a pulsar "Registrar conteo": no se registrará dos veces.'
const REJECTED = 'No se registró nada. Vuelve a contar los productos marcados, o quítalos del resumen.'
const TOO_MANY = `Un conteo admite hasta ${ADJUSTMENT_MAX_LINES} productos. Registra estos y sigue con los demás en otro.`
const FILTERS = { stockStatus: STOCK_STATUSES } as const
const STOCK_OPTIONS = [
  { value: '', label: 'Todas las existencias' }, ...STOCK_STATUSES.map((value) => ({ value, label: STOCK_STATUS_LABELS[value] })),
]

/** Lo escrito para un producto. `expected`: las existencias que se veían al empezar a escribir. */
type Entry = { id: string; sku: string; name: string; expected: string; text: string; serverError?: string }

export function StockCountRoute() {
  return <ProductsGuard need="adjust"><StockCountPage /></ProductsGuard>
}

/** Conteo físico: se escribe lo contado de cada producto y se registra todo junto. Lo que no se cuenta no cambia. */
function StockCountPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const decimals = useQuantityDecimals(companyId)
  const list = useListQueryParams<never, { stockStatus: StockStatus }>({ filters: FILTERS })
  const { data, error, isFetching, refetch } = useGetProductsQuery(
    { companyId, page: list.page, size: PAGE_SIZE, q: list.q || undefined, type: 'PRODUCT', ...list.filters },
    { refetchOnMountOrArgChange: true })
  const [entries, setEntries] = useState<readonly Entry[]>([])
  const [notes, setNotes] = useState('')
  const [notice, setNotice] = useState<{ variant: 'success' | 'error'; text: string } | null>(null)
  const [adjust] = useAdjustStockMutation()
  const idempotency = useIdempotencyKey()

  const problemOf = (entry: Entry) => entry.serverError ?? countedProblem(entry.text, entry.expected, 'COUNT', decimals)
  const remove = (id: string) => setEntries((all) => all.filter((e) => e.id !== id))

  function write(product: ProductListItem, text: string) {
    setNotice(null)
    if (text.trim() === '') return remove(product.id)
    setEntries((all) => {
      const current = all.find((e) => e.id === product.id)
      // Tras un rechazo se cuenta de nuevo, contra las existencias que se ven ahora.
      const expected = current && !current.serverError ? current.expected : product.currentStock as string
      const entry: Entry = { id: product.id, sku: product.sku, name: product.name, expected, text }
      return current ? all.map((e) => (e === current ? entry : e)) : [...all, entry]
    })
  }

  async function send(body: AdjustStockRequest) {
    setNotice(null)
    const { data: result, error: failure } = await adjust({ companyId, body, idempotencyKey: idempotency.keyFor(body) })
    if (result) {
      idempotency.renew()
      setEntries([])
      setNotes('')
      setNotice({
        variant: 'success',
        text: `Conteo ${result.number} registrado. Productos contados: ${result.countedProducts}. Con diferencia: ${result.changedProducts}.`,
      })
      return
    }
    idempotency.rejected()
    if (isUncertainWrite(failure)) return setNotice({ variant: 'error', text: UNCERTAIN })
    const rejected = new Map<string, string>()
    for (const [field, message] of Object.entries(isApiError(failure) ? failure.fieldErrors : {})) {
      const line = /^lines\.(\d+)\./.exec(field)
      if (line) rejected.set(body.lines[Number(line[1])].productId, message)
    }
    setEntries((all) => all.map((e) => ({ ...e, serverError: rejected.get(e.id) })))
    setNotice({ variant: 'error', text: rejected.size > 0 ? REJECTED : getErrorMessage(failure) })
  }
  const [submit, saving] = useSingleSubmit(send)

  const columns: readonly Column<ProductListItem>[] = [
    { key: 'sku', header: 'SKU', render: (p) => p.sku },
    { key: 'name', header: 'Producto', render: (p) => p.name },
    { key: 'stock', header: 'En SaniGest', align: 'end', render: (p) => (p.currentStock === null ? '—' : formatQuantity(p.currentStock)) },
    {
      key: 'counted', header: 'Contado', align: 'end',
      render: (p) => {
        if (p.currentStock === null) return 'No controla existencias'
        const entry = entries.find((e) => e.id === p.id)
        return (
          <input className={styles.counted} inputMode="decimal" autoComplete="off" aria-label={`Contado de ${p.name}`} disabled={saving}
            aria-invalid={entry && problemOf(entry) ? true : undefined} value={entry?.text ?? ''} onChange={(e) => write(p, e.target.value)} />
        )
      },
    },
  ]
  const reviewColumns: readonly Column<Entry>[] = [
    {
      key: 'name', header: 'Producto',
      render: (e) => {
        const problem = problemOf(e)
        return <>{e.sku} · {e.name}{problem && <p className={styles.error}>{problem}</p>}</>
      },
    },
    { key: 'expected', header: 'En SaniGest', align: 'end', render: (e) => formatQuantity(e.expected) },
    { key: 'counted', header: 'Contado', align: 'end', render: (e) => formatQuantity(e.text) },
    {
      key: 'difference', header: 'Diferencia', align: 'end',
      render: (e) => {
        const counted = normalizeQuantity(e.text)
        return counted === null ? '—' : formatSignedQuantity(stockDifference(counted, e.expected))
      },
    },
  ]
  const tooMany = entries.length > ADJUSTMENT_MAX_LINES

  return (
    <>
      <BackLink to="/products" />
      <PageHeader title="Conteo físico"
        description="Escribe cuánto hay de cada producto. Los que dejes vacíos no cambian. Puedes buscar y cambiar de página sin perder lo escrito." />
      {notice && <Alert variant={notice.variant}>{notice.text}</Alert>}
      <ListPanel
        caption="Productos por contar"
        search={{ value: list.searchText, onChange: list.setSearchText, placeholder: 'Buscar nombre, código o categoría', label: 'Buscar producto' }}
        filter={{
          label: 'Existencias', value: list.filters.stockStatus ?? '', options: STOCK_OPTIONS,
          onChange: (value) => list.setFilter('stockStatus', value === '' ? undefined : (value as StockStatus)),
        }}
        showTotal noun="productos" columns={columns} rowKey={(p) => p.id} data={data} loading={isFetching}
        errorMessage={error ? getErrorMessage(error) : null} onRetry={() => void refetch()} onPageChange={list.setPage}
        emptyText="Todavía no hay productos registrados." noResultsText="No hay resultados." filtered={list.hasFilters} />
      {entries.length > 0 && (
        <Panel as="section" className={styles.review}>
          <h2>Resumen del conteo</h2>
          <DataTable bare caption="Resumen del conteo" columns={reviewColumns} rows={entries} rowKey={(e) => e.id}
            actions={(e) => <Button variant="link" disabled={saving} onClick={() => remove(e.id)} aria-label={`Quitar ${e.name}`}>Quitar</Button>} />
          <TextAreaField label="Observaciones" rows={2} maxLength={ADJUSTMENT_NOTES_MAX} placeholder="Ej.: Conteo de fin de mes"
            value={notes} disabled={saving} onChange={(e) => setNotes(e.target.value)} />
          {tooMany && <Alert variant="error">{TOO_MANY}</Alert>}
          <Actions>
            <Button loading={saving} loadingText="Registrando…" disabled={tooMany || entries.some((e) => problemOf(e) !== null)}
              onClick={() => void submit({
                reason: 'COUNT', notes: notes.trim() || null,
                lines: entries.map((e) => ({ productId: e.id, expectedStock: e.expected, countedStock: normalizeQuantity(e.text) as string })),
              })}>Registrar conteo</Button>
          </Actions>
        </Panel>
      )}
      <UnsavedChangesDialog when={entries.length > 0} />
    </>
  )
}
