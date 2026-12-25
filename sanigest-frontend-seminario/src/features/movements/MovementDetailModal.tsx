import { useRef } from 'react'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { getErrorMessage } from '@/shared/api'
import { featureFlags } from '@/shared/config/env'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatMoney } from '@/shared/lib/money'
import { printSection } from '@/shared/lib/printSection'
import { Actions, Alert, Button, DetailList, LinkButton, Modal, Spinner } from '@/shared/ui'
import { useGetMovementQuery } from './api/movementsApi'
import { useMovementsAccess } from './model/movementsAccess'
import { ACCOUNT_LABELS, METHOD_LABELS, ORIGIN_LABELS, TYPE_LABELS, type MovementDetail } from './model/types'
import styles from './Movements.module.css'

export const DETAIL_TITLE = 'Detalle del movimiento'
export const OPEN_ORIGIN = 'Consultar origen'
export const NO_ACCOUNT = 'No especificada'
export const MOCK_ORIGIN_HINT = 'Movimiento de prueba: su origen no existe'

/** `#detalle-movimiento` de la maqueta. Solo lectura: un movimiento no se edita ni se anula. */
export function MovementDetailModal({ id, onClose }: { /** `null` = cerrado. */ id: string | null; onClose: () => void }) {
  return (
    <Modal open={id !== null} title={DETAIL_TITLE} onClose={onClose} className={styles.detailModal}>
      {id !== null && <DetailBody id={id} />}
    </Modal>
  )
}

function DetailBody({ id }: { id: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { data, error, isFetching, refetch } = useGetMovementQuery({ companyId, id })
  const ref = useRef<HTMLDivElement>(null)
  if (data) {
    return (
      <div ref={ref} className={styles.details}>
        <DetailList items={detailItems(data)} />
        <div className={`${styles.summary} ${styles.printHidden}`}>
          <Actions>
            <OriginLink movement={data} />
            {/* Se imprime el diálogo entero, con su título. */}
            <Button variant="secondary" onClick={() => printSection(ref.current?.closest('dialog'))}>Imprimir</Button>
          </Actions>
        </div>
      </div>
    )
  }
  if (error && !isFetching) {
    return (
      <Alert variant="error">
        <p>{getErrorMessage(error)}</p>
        <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>
      </Alert>
    )
  }
  return <Spinner />
}

function detailItems(m: MovementDetail) {
  return [
    { label: 'Referencia', value: m.number },
    { label: 'Fecha', value: formatBusinessDate(m.date) },
    { label: 'Concepto', value: m.concept },
    { label: 'Tipo', value: TYPE_LABELS[m.type] },
    { label: 'Categoría', value: m.category },
    { label: 'Origen', value: ORIGIN_LABELS[m.origin] },
    { label: 'Medio', value: m.method && METHOD_LABELS[m.method] },
    // Los cobros y pagos aún no guardan la cuenta (docs/movement-api.md del backend).
    { label: 'Cuenta', value: m.account ? ACCOUNT_LABELS[m.account] : NO_ACCOUNT },
    { label: 'Destino', value: m.destinationAccount && ACCOUNT_LABELS[m.destinationAccount] },
    { label: 'Importe', value: formatMoney(m.amount) },
    { label: 'Entidad', value: m.party },
    { label: 'Comprobante', value: m.reference },
    { label: 'Observaciones', value: m.notes },
    { label: 'Registrado por', value: `${m.createdBy} · ${formatDateTime(m.createdAt)}` },
  ].map(({ label, value }) => ({ label, value: value || '—' }))
}

/** La cuenta por cobrar o por pagar del movimiento. Oculto en los manuales y sin acceso a ese módulo. */
function OriginLink({ movement: { origin, sourceId } }: { movement: MovementDetail }) {
  const { canOpenOrigin } = useMovementsAccess()
  if (sourceId === null || !canOpenOrigin(origin)) return null
  // Los cobros y pagos del mock no existen en sus módulos: el enlace llevaría a un 404.
  if (featureFlags.mockMovements) return <Button variant="secondary" disabled title={MOCK_ORIGIN_HINT}>{OPEN_ORIGIN}</Button>
  return <LinkButton to={`${origin === 'COLLECTION' ? '/receivables' : '/payables'}/${sourceId}`}>{OPEN_ORIGIN}</LinkButton>
}
