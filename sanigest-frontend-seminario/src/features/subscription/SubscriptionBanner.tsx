import { skipToken } from '@reduxjs/toolkit/query'
import { Link } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { formatDate, formatDateTime } from '@/shared/lib/formatDate'
import { useNow } from '@/shared/hooks/useNow'
import { Alert } from '@/shared/ui'
import { useGetSubscriptionQuery } from './api/subscriptionApi'
import { PLAN_LABELS, suspendedText, trialDaysLeft } from './model/types'
import { ContactSupport } from './ContactSupport'
import styles from './subscription.module.css'

const TRIAL_NOTICE_DAYS = 7

/**
 * Aviso sobre las pantallas de la empresa. "Solo lectura" lo ve todo el equipo (viene con los permisos); los días de
 * prueba y los avisos de vencimiento, solo quien puede ver la suscripción.
 */
export function SubscriptionBanner() {
  const companyId = useAppSelector(selectActiveCompanyId)
  const { permissions } = useActivePermissions()
  const canRead = usePermission('SUBSCRIPTION_READ')
  const { currentData } = useGetSubscriptionQuery(canRead && companyId !== null ? companyId : skipToken)
  const now = useNow(60_000).getTime()
  const link = canRead ? <Link to="/team/subscription">Ver suscripción</Link> : 'Avisa al propietario de la empresa.'

  if (permissions?.readOnly && companyId !== null && currentData?.status === 'SUSPENDED') {
    return (
      <div className={styles.banner}>
        <Alert variant="error" title="SaniGest suspendió esta empresa">
          <p className={styles.bannerText}>{suspendedText(currentData)} {link}</p>
          <ContactSupport companyId={companyId} />
        </Alert>
      </div>
    )
  }
  if (permissions?.readOnly) {
    return (
      <div className={styles.banner}>
        <Alert variant="error" title="Empresa en solo lectura">
          {currentData && 'La suscripción venció. '}Puedes consultar los datos, pero no registrar nada nuevo. Si la DGII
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
  if (currentData.status === 'TRIAL') {
    const days = trialDaysLeft(currentData, now)
    if (days > TRIAL_NOTICE_DAYS) {
      return (
        <p className={`${styles.banner} ${styles.trial}`}>
          Prueba {PLAN_LABELS[currentData.plan]}: quedan {days} días · <Link to="/team/subscription">Ver planes</Link>
        </p>
      )
    }
    return (
      <div className={styles.banner}>
        <Alert>Tu prueba gratis termina el {formatDate(currentData.periodEnd)}. {link}</Alert>
      </div>
    )
  }
  return null
}
