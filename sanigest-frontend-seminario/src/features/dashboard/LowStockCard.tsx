import { Link } from 'react-router'
import { useGetProductsQuery } from '@/features/products/api/productsApi'
import { STOCK_STATUS_LABELS, type StockStatus } from '@/features/products/model/types'
import { Badge } from '@/shared/ui'
import { Card, CardError } from './Card'
import styles from './Dashboard.module.css'

const ROWS = 5
const quantity = new Intl.NumberFormat('es-DO', { maximumFractionDigits: 4 })
const TONES = { OUT_OF_STOCK: 'danger', LOW: 'warning', AT_MINIMUM: 'info', AVAILABLE: 'neutral' } as const satisfies Record<StockStatus, string>

/**
 * Productos activos por reponer: agotados, bajo el mínimo y en el mínimo, en ese orden. El listado filtra por un solo
 * estado, así que son tres consultas. Las existencias cambian de forma asíncrona: se piden siempre al abrir.
 */
export function LowStockCard({ companyId }: { companyId: number }) {
  const options = { skip: !companyId, refetchOnMountOrArgChange: true }
  const args = { companyId, size: ROWS, status: 'ACTIVE' } as const
  const out = useGetProductsQuery({ ...args, stockStatus: 'OUT_OF_STOCK' }, options)
  const low = useGetProductsQuery({ ...args, stockStatus: 'LOW' }, options)
  const minimum = useGetProductsQuery({ ...args, stockStatus: 'AT_MINIMUM' }, options)
  const queries = [out, low, minimum]
  const failed = queries.some((q) => q.error && !q.currentData)
  const ready = !failed && queries.every((q) => q.currentData)
  const total = queries.reduce((n, q) => n + (q.currentData?.totalElements ?? 0), 0)
  const products = queries.flatMap((q) => q.currentData?.items ?? []).slice(0, ROWS)
  return (
    <Card title="Stock bajo"
      subtitle={ready && total > 0 ? `${total} ${total === 1 ? 'producto' : 'productos'} por reponer · ${out.currentData!.totalElements} sin existencias` : undefined}
      actions={ready && total > 0 && <Link to="/products">Ver productos</Link>}>
      {failed && <CardError onRetry={() => queries.forEach((q) => void q.refetch())}>No se pudo cargar el stock bajo.</CardError>}
      {!ready && !failed && <div className={styles.listSkeleton} aria-label="Cargando stock bajo" />}
      {ready && total === 0 && <p className={styles.empty}>Todos los productos están por encima de su mínimo.</p>}
      {ready && total > 0 && (
        <ul className={styles.rows} aria-label="Productos con stock bajo">
          {products.map((p) => (
            <li key={p.id}>
              <div>
                <Link to={`/products/${p.id}`}>{p.name}</Link>
                <small>Quedan {quantity.format(Number(p.currentStock ?? 0))} · mínimo {quantity.format(Number(p.minStock ?? 0))}</small>
              </div>
              {p.stockStatus && <Badge tone={TONES[p.stockStatus]}>{STOCK_STATUS_LABELS[p.stockStatus]}</Badge>}
            </li>
          ))}
        </ul>
      )}
    </Card>
  )
}
