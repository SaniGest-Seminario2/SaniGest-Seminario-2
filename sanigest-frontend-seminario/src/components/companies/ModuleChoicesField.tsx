import { CheckboxField } from '@/components/ui'
import { MODULE_TEXTS } from '@/constants/company'
import { translator } from '@/shared/i18n'
import type { CompanyModule, ModuleChoices } from '@/types/company'
import styles from './ModuleChoicesField.module.css'

const t = translator('onboarding')

/** Modules that a new company can turn on or off, with the ones suggested already marked. */
export function ModuleChoicesField({ choices, onChange }: { choices: ModuleChoices; onChange: (module: CompanyModule, enabled: boolean) => void }) {
  return (
    <fieldset className={styles.choices}>
      <legend>{t('modulesTitle')}</legend>
      <p>{t('modulesHint')}</p>
      {(Object.keys(choices) as CompanyModule[]).map((module) => (
        <CheckboxField key={module} label={MODULE_TEXTS[module]?.name ?? module} hint={MODULE_TEXTS[module]?.description}
          checked={choices[module]} onChange={(event) => onChange(module, event.target.checked)} />
      ))}
    </fieldset>
  )
}
