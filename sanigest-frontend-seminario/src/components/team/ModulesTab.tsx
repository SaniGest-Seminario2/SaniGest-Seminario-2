import { useState } from 'react'
import { useGetCompanyModulesQuery, useUpdateCompanyModuleMutation } from '@/apis/company/modulesApi'
import { Toast } from '@/components/common/Toast'
import { Alert, Badge, Button, CheckboxField, ConfirmDialog, Panel, Spinner } from '@/components/ui'
import { MODULE_TEXTS } from '@/constants/company'
import { getErrorMessage, isUncertainWrite } from '@/errors/apiError'
import { useToast } from '@/hooks/common/useToast'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { usePermission } from '@/hooks/company/usePermission'
import { translator } from '@/shared/i18n'
import type { CompanyModuleBody } from '@/types/company'
import { PLAN_LABELS } from '@/types/subscription'
import styles from './ModulesTab.module.css'

const t = translator('company')
const common = translator('common')

type OfferedModule = CompanyModuleBody & { name: string; description: string }

/** The modules that have screens, in the server's order. */
const findOffered = (modules: readonly CompanyModuleBody[]): OfferedModule[] => modules.flatMap((body) => {
  const texts = MODULE_TEXTS[body.module]
  return texts ? [{ ...body, ...texts }] : []
})

export function ModulesTab() {
  const companyId = useActiveCompanyId() as number
  const canUpdate = usePermission('COMPANY_SETTINGS_UPDATE')
  const { currentData, error, refetch } = useGetCompanyModulesQuery(companyId)
  const [update, { isLoading, error: updateError }] = useUpdateCompanyModuleMutation()
  const [turningOff, setTurningOff] = useState<OfferedModule | null>(null)
  const [toast, showToast] = useToast()

  if (!currentData) {
    if (!error) return <Spinner label={t('loadingModules')} />
    return (
      <Alert variant="error">
        <p>{getErrorMessage(error)}</p>
        <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
      </Alert>
    )
  }

  const modules = findOffered(currentData)
  const optional = modules.filter((module) => !module.locked || !module.enabled)
  const basic = modules.filter((module) => module.locked && module.enabled)
  const switchModule = async ({ module, name }: OfferedModule, enabled: boolean) => {
    const { data } = await update({ companyId, module, enabled })
    setTurningOff(null)
    if (data) showToast(t(enabled ? 'moduleTurnedOn' : 'moduleTurnedOff', { module: name }))
  }
  const related = turningOff ? modules.filter((module) => module.enabled && module.requirements.includes(turningOff.module)) : []

  return (
    <>
      <Toast {...toast} />
      <Panel className={styles.panel}>
        <h2>{t('modules')}</h2>
        <p className={styles.muted}>{t('modulesText')}</p>
        {!canUpdate && <Alert>{t('modulesReadOnly')}</Alert>}
        {updateError && <Alert variant="error">{isUncertainWrite(updateError) ? t('modulesUncertain') : getErrorMessage(updateError)}</Alert>}
        <h3>{t('optionalModules')}</h3>
        <ul className={styles.cards}>
          {optional.map((module) => (
            <li key={module.module} className={styles.card}>
              <CheckboxField role="switch" label={module.name} checked={module.enabled} disabled={!canUpdate || module.locked || isLoading}
                onChange={() => { if (module.enabled) setTurningOff(module); else void switchModule(module, true) }} />
              <p>{module.description}</p>
              <Badge tone={module.plan === 'PRO' ? 'info' : 'neutral'}>
                {module.plan === 'PRO' ? t('moduleInPlan', { plan: PLAN_LABELS.PRO }) : t('moduleInEveryPlan')}
              </Badge>
            </li>
          ))}
        </ul>
        <h3>{t('basicModules')}</h3>
        <ul className={styles.cards}>
          {basic.map((module) => (
            <li key={module.module} className={styles.card}>
              <strong>{module.name}</strong>
              <p>{module.description}</p>
            </li>
          ))}
        </ul>
      </Panel>
      <ConfirmDialog open={turningOff !== null} title={t('turnModuleOff', { module: turningOff?.name ?? '' })} confirmLabel={t('turnOff')} danger
        loading={isLoading} onCancel={() => setTurningOff(null)}
        description={(
          <>
            <p>{t('turnModuleOffText')}</p>
            {related.length > 0 && <p>{t('turnModuleOffRelated', { modules: related.map((module) => module.name).join(', ') })}</p>}
          </>
        )}
        onConfirm={() => { if (turningOff) void switchModule(turningOff, false) }} />
    </>
  )
}
