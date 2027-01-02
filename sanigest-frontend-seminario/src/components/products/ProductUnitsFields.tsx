import { useFieldArray, useWatch, type Control, type FieldErrors, type UseFormRegister } from 'react-hook-form'
import { OTHER_UNITS_MAX, type ProductFormInput, type ProductFormOutput } from '@/schemas/products'
import { translator } from '@/shared/i18n'
import { Button, CheckboxField, SelectField, TextField } from '@/components/ui'
import { PRODUCT_UNIT_LABELS, unitsOf } from '@/types/products'
import styles from './ProductUnitsFields.module.css'

const t = translator('products')
const common = translator('common')
const doc = translator('documents')

type ProductUnitsFieldsProps = {
  control: Control<ProductFormInput, unknown, ProductFormOutput>
  register: UseFormRegister<ProductFormInput>
  errors: FieldErrors<ProductFormInput>['units']
}

/** The boxes, packages... an item is also bought or sold in, each with what it holds and its barcode. */
export function ProductUnitsFields({ control, register, errors }: ProductUnitsFieldsProps) {
  const units = useFieldArray({ control, name: 'units' })
  const [ownUnit, values] = useWatch({ control, name: ['unit', 'units'] })
  const unused = unitsOf('PRODUCT').filter((unit) => unit !== ownUnit && !values.some((other) => other.unit === unit))
  // A box is what is usually missing.
  const next = unused.includes('BOX') ? 'BOX' : unused[0]
  return (
    <div className={styles.units}>
      <p className={styles.hint}>{t('otherUnitsHint')}</p>
      {units.fields.map((item, index) => {
        const problems = errors?.[index]
        const number = index + 1
        return (
          <div key={item.id} className={styles.unit} role="group" aria-label={t('otherUnitNumber', { number })}>
            <SelectField label={doc('unit')} required {...register(`units.${index}.unit`)} value={values[index]?.unit} error={problems?.unit?.message}
              options={unitsOf('PRODUCT').map((unit) => ({ value: unit, label: PRODUCT_UNIT_LABELS[unit] }))} />
            <TextField label={t('unitHolds', { unit: PRODUCT_UNIT_LABELS[ownUnit] })} required inputMode="decimal" autoComplete="off" placeholder={t('stockExample', { quantity: 12 })}
              {...register(`units.${index}.factor`)} error={problems?.factor?.message} />
            <TextField label={t('barcode')} autoComplete="off" placeholder={t('barcodeExample')} {...register(`units.${index}.barcode`)} error={problems?.barcode?.message} />
            <div className={styles.uses}>
              <CheckboxField label={t('unitForSale')} {...register(`units.${index}.forSale`)} />
              <CheckboxField label={t('unitForPurchase')} {...register(`units.${index}.forPurchase`)} />
            </div>
            <Button variant="link" aria-label={t('removeUnit', { number })} onClick={() => units.remove(index)}>{common('delete')}</Button>
          </div>
        )
      })}
      {next && units.fields.length < OTHER_UNITS_MAX && (
        <Button variant="secondary" onClick={() => units.append({ unit: next, factor: '', barcode: '', forSale: true, forPurchase: true })}>{t('addUnit')}</Button>
      )}
    </div>
  )
}
