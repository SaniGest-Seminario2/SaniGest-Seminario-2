import { Button, TextField } from '@/components/ui'
import type { VariantProblems } from '@/schemas/variants'
import { translator } from '@/shared/i18n'
import styles from './VariantsForm.module.css'

const t = translator('products')

/** `known`: the values that variants already use, which stay; `text`: the ones being typed, separated by commas. */
export type AttributeDraft = { name: string; known: readonly string[]; text: string }

type VariantAttributesProps = {
  attributes: readonly AttributeDraft[]
  problems: VariantProblems
  disabled: boolean
  canAdd: boolean
  onChange: (attributes: readonly AttributeDraft[]) => void
}

/** What tells the variants apart. Once there are any, only values can be added. */
export function VariantAttributes({ attributes, problems, disabled, canAdd, onChange }: VariantAttributesProps) {
  const replace = (index: number, changes: Partial<AttributeDraft>) =>
    onChange(attributes.map((attribute, position) => (position === index ? { ...attribute, ...changes } : attribute)))
  return (
    <div className={styles.attributes}>
      {attributes.map(({ name, known, text }, index) => {
        const number = index + 1
        const locked = known.length > 0
        return (
          // Without an id of their own: they are only added at the end.
          <div key={index} className={styles.attribute}>
            <TextField label={t('attributeName', { number })} required autoComplete="off" placeholder={t('attributeExample')} readOnly={locked}
              value={name} disabled={disabled} error={problems[`attributes[${index}].name`]} onChange={(event) => replace(index, { name: event.target.value })} />
            <TextField label={locked ? t('moreValues', { name }) : t('attributeValues', { number })} required={!locked} autoComplete="off"
              placeholder={t('valuesExample')} hint={locked ? t('currentValues', { values: known.join(', ') }) : t('valuesHint')} value={text} disabled={disabled}
              error={problems[`attributes[${index}].values`]} onChange={(event) => replace(index, { text: event.target.value })} />
            {!locked && attributes.length > 1 && (
              <Button variant="link" disabled={disabled} aria-label={t('removeAttribute', { number })}
                onClick={() => onChange(attributes.filter((_, position) => position !== index))}>{t('remove')}</Button>
            )}
          </div>
        )
      })}
      {canAdd && <Button variant="secondary" disabled={disabled} onClick={() => onChange([...attributes, { name: '', known: [], text: '' }])}>{t('addAttribute')}</Button>}
    </div>
  )
}
