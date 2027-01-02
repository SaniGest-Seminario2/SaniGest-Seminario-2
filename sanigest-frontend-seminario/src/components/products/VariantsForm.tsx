import { useState } from 'react'
import { useNavigate } from 'react-router'
import { useCreateProductVariantsMutation } from '@/apis/products/productsApi'
import { UnsavedChangesDialog } from '@/components/common/UnsavedChangesDialog'
import { Alert, Button, CheckboxField, DataTable, formStyles as form, Panel, SelectField, TextField, type Column } from '@/components/ui'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/errors/apiError'
import { useQuantityDecimals } from '@/hooks/company-settings/useQuantityDecimals'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { EMPTY_DRAFT, variantProblems, type VariantDraft, type VariantProblems } from '@/schemas/variants'
import {
  ATTRIBUTES_MAX, combinationKey, COMBINATIONS_MAX, combine, countCombinations, describeValues, splitValues, valuesOf, VARIANTS_MAX,
} from '@/services/products/variants'
import { translator } from '@/shared/i18n'
import { formatMoneyAmount, normalizeMoney } from '@/shared/lib/money'
import { normalizeQuantity } from '@/shared/lib/quantity'
import type { FromList } from '@/shared/lib/recordNavigation'
import { LEAVE_CONFIRMED } from '@/shared/lib/unsavedChanges'
import { TRACKING_LABELS, TRACKINGS, type NewProductVariant, type ProductDetail, type ProductListItem } from '@/types/products'
import { VariantAttributes, type AttributeDraft } from './VariantAttributes'
import styles from './VariantsForm.module.css'

const t = translator('products')
const common = translator('common')

type DraftField = keyof typeof EMPTY_DRAFT
type Row = VariantDraft & { key: string; chosen: boolean }

const TRACKING_OPTIONS = TRACKINGS.map((value) => ({ value, label: TRACKING_LABELS[value] }))

type VariantsFormProps = {
  product: ProductDetail
  /** The ones it already has. */
  existing: readonly ProductListItem[]
  from: FromList
}

/** Attributes of an item and the combinations of them that are sold. Each one starts with what the item has. */
export function VariantsForm({ product, existing, from }: VariantsFormProps) {
  const navigate = useNavigate()
  const decimals = useQuantityDecimals(product.companyId)
  const [create] = useCreateProductVariantsMutation()
  const [attributes, setAttributes] = useState<readonly AttributeDraft[]>(product.hasVariants
    ? product.attributes.map(({ name, values }) => ({ name, known: values, text: '' })) : [{ name: '', known: [], text: '' }])
  const [drafts, setDrafts] = useState<Readonly<Record<string, Partial<Row>>>>({})
  const sibling = existing.at(0)
  const [trackInventory, setTrackInventory] = useState(sibling ? sibling.currentStock !== null : product.trackInventory)
  const [tracking, setTracking] = useState<ProductDetail['tracking']>(product.tracking)
  const [minStock, setMinStock] = useState(sibling?.minStock ?? product.minStock ?? '5')
  const [dirty, setDirty] = useState(false)
  const [checked, setChecked] = useState(false)
  const [rejected, setRejected] = useState<VariantProblems>({})
  const [notice, setNotice] = useState<string | null>(null)

  const definition = attributes.map(({ name, known, text }) => ({ name: name.trim(), values: [...known, ...splitValues(text, known)] }))
  const taken = new Set(existing.map((variant) => combinationKey(valuesOf(variant))))
  const tooMany = countCombinations(definition) > COMBINATIONS_MAX
  const rows: Row[] = tooMany ? [] : combine(definition).filter((values) => !taken.has(combinationKey(values))).map((values) => {
    const key = combinationKey(values)
    return { ...EMPTY_DRAFT, chosen: true, ...drafts[key], key, values }
  })
  const chosen = rows.filter((row) => row.chosen)
  const withOpeningStock = trackInventory && tracking === 'NONE'
  const problems: VariantProblems = {
    ...(checked && variantProblems({ attributes: definition, variants: chosen, trackInventory, minStock }, decimals, VARIANTS_MAX - existing.length)),
    ...rejected,
  }
  const problemOf = (row: Row, field: DraftField | 'values') => problems[`variants[${chosen.indexOf(row)}].${field}`]

  /** What the server rejected is by position: it is no longer valid once something changes. */
  function change(apply: () => void) {
    setDirty(true)
    setRejected({})
    setNotice(null)
    apply()
  }
  const changeRow = (key: string, changes: Partial<Row>) => change(() => setDrafts((all) => ({ ...all, [key]: { ...all[key], ...changes } })))

  const [submit, saving] = useSingleSubmit(async () => {
    setChecked(true)
    setNotice(null)
    const invalid = variantProblems({ attributes: definition, variants: chosen, trackInventory, minStock }, decimals, VARIANTS_MAX - existing.length)
    if (tooMany || Object.keys(invalid).length > 0) return
    try {
      await create({
        companyId: product.companyId, id: product.id,
        body: {
          version: product.version, attributes: definition, trackInventory,
          ...(trackInventory && { tracking, minStock: normalizeQuantity(minStock) as string }),
          variants: chosen.map((row) => toNewVariant(row, withOpeningStock)),
        },
      }).unwrap()
    } catch (error) {
      if (isUncertainWrite(error)) return setNotice(t('variantsUncertain'))
      const fields = isApiError(error) ? error.fieldErrors : {}
      setRejected(fields)
      if (!Object.keys(fields).every(isShown)) setNotice(Object.entries(fields).filter(([field]) => !isShown(field)).map(([, text]) => text).join(' '))
      else if (Object.keys(fields).length === 0) setNotice(getErrorMessage(error, { 409: t('variantsConflict') }))
      return
    }
    void navigate(`/products/${product.id}?tab=variants`, { replace: true, state: { ...from, ...LEAVE_CONFIRMED, saved: true } })
  })

  /** An input of the table. `placeholder`: what it takes if it is left empty. */
  const inputColumn = (field: DraftField, header: string, placeholder?: string): Column<Row> => ({
    key: field, header, align: field === 'sku' || field === 'barcode' ? undefined : 'end',
    render: (row) => {
      const problem = row.chosen ? problemOf(row, field) : undefined
      return (
        <>
          <input className={field === 'sku' || field === 'barcode' ? styles.input : styles.amount} autoComplete="off" placeholder={placeholder}
            inputMode={field === 'sku' || field === 'barcode' ? undefined : 'decimal'} disabled={saving || !row.chosen} value={row[field]}
            aria-label={t('fieldOf', { field: header, name: describeValues(row.values) })} aria-invalid={problem ? true : undefined}
            onChange={(event) => changeRow(row.key, { [field]: event.target.value })} />
          {problem && <p className={styles.error}>{problem}</p>}
        </>
      )
    },
  })
  const columns: readonly Column<Row>[] = [
    {
      key: 'values', header: t('variant'),
      render: (row) => (
        <CheckboxField label={describeValues(row.values)} checked={row.chosen} disabled={saving} error={row.chosen ? problemOf(row, 'values') : undefined}
          onChange={(event) => changeRow(row.key, { chosen: event.target.checked })} />
      ),
    },
    inputColumn('sku', 'SKU', t('automatic')),
    inputColumn('barcode', t('barcode')),
    ...(product.cost === null ? [] : [inputColumn('cost', t('cost'), formatMoneyAmount(product.cost))]),
    inputColumn('price', t('priceBeforeTax'), formatMoneyAmount(product.price)),
    ...(withOpeningStock ? [inputColumn('initialStock', t('openingStock'), '0')] : []),
  ]

  return (
    <Panel className={form.panel}>
      {notice && <Alert variant="error">{notice}</Alert>}
      <form className={form.sections} noValidate onSubmit={(event) => { event.preventDefault(); void submit(undefined) }}>
        <div>
          <h2>{product.hasVariants ? t('addVariantsTo', { name: product.name }) : t('createVariantsOf', { name: product.name })}</h2>
          {!product.hasVariants && <p className={form.intro}>{t('becomesParent')}</p>}
        </div>

        <h3>{t('attributes')}</h3>
        <VariantAttributes attributes={attributes} problems={problems} disabled={saving} canAdd={!product.hasVariants && attributes.length < ATTRIBUTES_MAX}
          onChange={(next) => change(() => setAttributes(next))} />

        <h3>{t('stockControl')}</h3>
        <div className={form.grid}>
          <div className={form.wide}>
            <CheckboxField label={t('trackStock')} checked={trackInventory} disabled={saving} error={problems.trackInventory}
              onChange={(event) => change(() => setTrackInventory(event.target.checked))} />
          </div>
          {trackInventory && (
            <>
              <SelectField label={t('tracking')} options={TRACKING_OPTIONS} value={tracking} disabled={saving} error={problems.tracking}
                onChange={(event) => change(() => setTracking(event.target.value as ProductDetail['tracking']))} />
              <TextField label={t('minStock')} required inputMode="decimal" autoComplete="off" hint={t('minStockOfEach')} value={minStock} disabled={saving}
                error={problems.minStock} onChange={(event) => change(() => setMinStock(event.target.value))} />
            </>
          )}
        </div>

        <h3>{t('variants')}</h3>
        <div className={styles.combinations}>
          <p>{tooMany ? t('tooManyCombinations', { max: COMBINATIONS_MAX }) : rows.length === 0 ? t('noCombinations') : t('variantsHint')}</p>
          {rows.length > 0 && <DataTable caption={t('variants')} columns={columns} rows={rows} rowKey={(row) => row.key} />}
          {problems.variants && <p className={styles.error} role="alert">{problems.variants}</p>}
        </div>

        <div className={form.actions}>
          <Button variant="secondary" disabled={saving} onClick={() => void navigate(`/products/${product.id}`, { replace: true, state: from })}>{common('cancel')}</Button>
          <Button type="submit" loading={saving} loadingText={common('saving')} disabled={tooMany}>{t('createVariants', { count: chosen.length })}</Button>
        </div>
      </form>
      <UnsavedChangesDialog when={dirty} />
    </Panel>
  )
}

/** Fields that show their own error; any other goes to the notice at the top. */
const isShown = (field: string) =>
  /^(attributes\[\d+\]\.(name|values)|variants(\[\d+\]\.(values|sku|barcode|cost|price|initialStock))?|minStock|tracking|trackInventory)$/.test(field)

function toNewVariant(row: VariantDraft, withOpeningStock: boolean): NewProductVariant {
  const variant: NewProductVariant = { values: row.values }
  if (row.sku.trim()) variant.sku = row.sku.trim()
  if (row.barcode.trim()) variant.barcode = row.barcode.trim()
  if (row.cost.trim()) variant.cost = normalizeMoney(row.cost) as string
  if (row.price.trim()) variant.price = normalizeMoney(row.price) as string
  if (withOpeningStock && row.initialStock.trim()) variant.initialStock = normalizeQuantity(row.initialStock) as string
  return variant
}
