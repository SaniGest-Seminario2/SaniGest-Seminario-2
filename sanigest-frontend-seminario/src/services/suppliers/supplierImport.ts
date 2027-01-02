import { columnTexts, inEveryLanguage, optionNames, optionsOf, type ImportColumn } from '@/services/data-import/importColumns'
import type { ImportSpec } from '@/services/data-import/importFile'
import { issuesByField } from '@/services/data-import/issuesByField'
import { restoreZeros } from '@/services/data-import/cellValues'
import { translator } from '@/shared/i18n'
import { toCreateSupplierRequest } from './supplierMappers'
import { SUPPLIER_FORM_DEFAULTS, supplierSchema, type SupplierFormInput } from '@/schemas/suppliers'
import {
  CREDIT_TERM_DAYS, creditTermLabel, SUPPLIER_CATEGORY_LABELS, SUPPLIER_PAYMENT_TERM_LABELS, SUPPLIER_STATUS_LABELS, SUPPLY_TYPE_LABELS,
  type CreateSupplierRequest,
} from '@/types/suppliers'

const t = translator('suppliers')

type Field = keyof SupplierFormInput

export const ONLY_CREDIT = t('onlyCredit')

const text = translator('imports')

export const SUPPLIER_COLUMNS: readonly ImportColumn<Field>[] = [
  { field: 'name', ...columnTexts('supplierName'), required: true, width: 34, example: text('example_supplier') },
  { field: 'taxId', ...columnTexts('supplierTaxId'), required: true, width: 18, text: true, example: '401-00755-1' },
  { field: 'contactName', ...columnTexts('contact'), width: 24, example: text('example_contact') },
  { field: 'phone', ...columnTexts('phone'), width: 18, text: true, example: '809-555-1234' },
  { field: 'email', ...columnTexts('email'), width: 28, text: true, example: 'ventas@delcibao.do' },
  { field: 'address', ...columnTexts('address'), width: 34, example: text('example_address') },
  {
    field: 'supplyType', ...columnTexts('supplyType'), width: 22, example: SUPPLY_TYPE_LABELS.PRODUCTS,
    options: optionsOf(SUPPLY_TYPE_LABELS, optionNames('suppliers', 'supply')),
  },
  {
    field: 'category', ...columnTexts('category', 'supplierCategory'), width: 26, example: SUPPLIER_CATEGORY_LABELS.MATERIALS_AND_SUPPLIES,
    options: optionsOf(SUPPLIER_CATEGORY_LABELS, optionNames('suppliers', 'category')),
  },
  {
    field: 'paymentTerm', ...columnTexts('paymentTerm'), width: 18, example: SUPPLIER_PAYMENT_TERM_LABELS.CREDIT,
    options: optionsOf(SUPPLIER_PAYMENT_TERM_LABELS, optionNames('documents', 'condition')),
  },
  {
    field: 'creditTermDays', ...columnTexts('creditTerm'), width: 16, example: creditTermLabel(30),
    options: CREDIT_TERM_DAYS.map((days) => ({
      value: String(days), label: creditTermLabel(days),
      aliases: [String(days), ...inEveryLanguage('common', 'days_other').map((name) => name.replace('{{count}}', String(days)))],
    })),
  },
  {
    field: 'status', ...columnTexts('status'), width: 12, example: SUPPLIER_STATUS_LABELS.ACTIVE,
    options: optionsOf(SUPPLIER_STATUS_LABELS, optionNames('common', 'status')),
  },
  { field: 'notes', ...columnTexts('notes'), width: 34, example: text('example_notes') },
]

export const supplierImport: ImportSpec<Field, CreateSupplierRequest> = {
  columns: SUPPLIER_COLUMNS,
  parse: (values) => {
    const filled = Object.fromEntries(Object.entries(values).filter(([, value]) => value !== '')) as Partial<SupplierFormInput>
    const parsed = supplierSchema.safeParse({ ...SUPPLIER_FORM_DEFAULTS, category: 'OTHER', ...filled, taxId: restoreZeros(values.taxId) })
    if (!parsed.success) return { errors: issuesByField(parsed.error) }
    // The form disables the term with Contado; here the file contradicts itself and which one is right is not guessed.
    if (parsed.data.paymentTerm === 'CASH' && parsed.data.creditTermDays !== '') return { errors: { creditTermDays: ONLY_CREDIT } }
    return { request: toCreateSupplierRequest(parsed.data) }
  },
  identity: ({ taxId }) => ({ key: `taxId:${taxId}`, field: 'taxId' }),
}
