import { skipToken } from '@reduxjs/toolkit/query'
import { Link } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { formatDate, formatDateTime } from '@/shared/lib/formatDate'
import { useNow } from '@/shared/hooks/useNow'
import { Alert } from '@/shared/ui'
import { useGetSubscriptionQuery } from './api/subscriptionApi'
import styles from './subscription.module.css'

const DAY_MS = 86_400_000
const TRIAL_NOTICE_DAYS = 7

/**
 * Aviso sobre las pantallas de la empresa. "Solo lectura" lo ve todo el equipo (viene con los permisos); los avisos de
 * vencimiento, solo quien puede ver la suscripción.
 */
export function SubscriptionBanner() {
  const companyId = useAppSelector(selectActiveCompanyId)
  const { permissions } = useActivePermissions()
  const canRead = usePermission('SUBSCRIPTION_READ')
  const { currentData } = useGetSubscriptionQuery(canRead && companyId !== null ? companyId : skipToken)
  const now = useNow(60_000).getTime()
  const link = canRead ? <Link to="/team/subscription">Ver suscripción</Link> : 'Avisa al propietario de la empresa.'

  if (permissions?.readOnly) {
    return (
      <div className={styles.banner}>
        <Alert variant="error" title="Empresa en solo lectura">
          La suscripción venció: puedes consultar los datos, pero no registrar nada nuevo. Si la DGII
          rechazó una factura, aún puedes corregir el cliente y reenviarla. {link}
        </Alert>
      </div>
    )
  }
  if (!currentData?.paymentsAvailable) return null
  if (currentData.status === 'PAST_DUE') {
    return (
      <div className={styles.banner}>
        <Alert variant="error" title="Pago pendiente">
          Paga antes del {formatDateTime(currentData.graceUntil)} para no quedar en solo lectura. {link}
        </Alert>
      </div>
    )
  }
  if (currentData.status === 'TRIAL' && Date.parse(currentData.periodEnd) - now < TRIAL_NOTICE_DAYS * DAY_MS) {
    return (
      <div className={styles.banner}>
        <Alert>Tu prueba gratis termina el {formatDate(currentData.periodEnd)}. {link}</Alert>
      </div>
    )
  }
  return null
}
