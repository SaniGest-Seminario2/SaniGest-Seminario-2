import { columnTexts, optionNames, optionsOf, type ImportColumn } from '@/services/data-import/importColumns'
import type { ImportSpec } from '@/services/data-import/importFile'
import { issuesByField } from '@/services/data-import/issuesByField'
import { restoreZeros } from '@/services/data-import/cellValues'
import { translator } from '@/shared/i18n'
import { countryCode, countryName, DEFAULT_COUNTRY } from '@/shared/lib/countries'
import { isValidRnc } from '@/shared/lib/dominicanTaxId'
import { toCreateCustomerRequest } from './customerMappers'
import { CUSTOMER_FORM_DEFAULTS, customerSchema, type CustomerFormInput } from '@/schemas/customers'
import {
  CATEGORY_LABELS, CUSTOMER_STATUS_LABELS, CUSTOMER_TYPE_LABELS, FISCAL_RECEIPT_LABELS, PAYMENT_TERM_LABELS,
  type CreateCustomerRequest,
} from '@/types/customers'

type Field = keyof CustomerFormInput

const text = translator('imports')

export const CUSTOMER_COLUMNS: readonly ImportColumn<Field>[] = [
  { field: 'fullName', ...columnTexts('customerName'), required: true, width: 34, example: text('example_customer') },
  {
    field: 'customerType', ...columnTexts('customerType'), width: 18, example: CUSTOMER_TYPE_LABELS.LEGAL_ENTITY,
    options: optionsOf(CUSTOMER_TYPE_LABELS, optionNames('customers', 'type')),
  },
  { field: 'taxId', ...columnTexts('customerTaxId'), width: 18, text: true, example: '401-00755-1' },
  { field: 'primaryPhone', ...columnTexts('mainPhone'), width: 18, text: true, example: '809-555-1234' },
  { field: 'email', ...columnTexts('email'), width: 28, text: true, example: 'compras@laeconomica.do' },
  { field: 'secondaryPhone', ...columnTexts('otherPhone'), width: 18, text: true, example: '829-555-0000' },
  { field: 'address', ...columnTexts('address'), width: 34, example: text('example_address') },
  { field: 'province', ...columnTexts('province'), width: 18, example: 'Santiago' },
  { field: 'municipality', ...columnTexts('municipality'), width: 18, example: text('example_municipality') },
  { field: 'country', ...columnTexts('country'), width: 20, example: countryName(DEFAULT_COUNTRY) },
  {
    field: 'fiscalReceiptType', ...columnTexts('receipt'), width: 22, example: FISCAL_RECEIPT_LABELS.TAX_CREDIT,
    options: optionsOf(FISCAL_RECEIPT_LABELS, optionNames('customers', 'receipt')),
  },
  {
    field: 'paymentTerm', ...columnTexts('paymentTerm'), width: 18, example: PAYMENT_TERM_LABELS.CREDIT,
    options: optionsOf(PAYMENT_TERM_LABELS, optionNames('documents', 'condition')),
  },
  {
    field: 'category', ...columnTexts('category', 'customerCategory'), width: 16, example: CATEGORY_LABELS.WHOLESALE,
    options: optionsOf(CATEGORY_LABELS, optionNames('customers', 'category')),
  },
  {
    field: 'status', ...columnTexts('status'), width: 12, example: CUSTOMER_STATUS_LABELS.ACTIVE,
    options: optionsOf(CUSTOMER_STATUS_LABELS, optionNames('common', 'status')),
  },
  { field: 'notes', ...columnTexts('notes'), width: 34, example: text('example_notes') },
]

export const customerImport: ImportSpec<Field, CreateCustomerRequest> = {
  columns: CUSTOMER_COLUMNS,
  parse: (values) => {
    const filled = Object.fromEntries(Object.entries(values).filter(([, value]) => value !== '')) as Partial<CustomerFormInput>
    const taxId = restoreZeros(values.taxId)
    const parsed = customerSchema.safeParse({
      ...CUSTOMER_FORM_DEFAULTS, customerType: isValidRnc(taxId) ? 'LEGAL_ENTITY' : 'INDIVIDUAL', ...filled, taxId,
      ...(values.country && { country: countryCode(values.country) }),
    })
    return parsed.success ? { request: toCreateCustomerRequest(parsed.data) } : { errors: issuesByField(parsed.error) }
  },
  identity: ({ taxId, fullName }) => (taxId
    ? { key: `taxId:${taxId}`, field: 'taxId' }
    : { key: `name:${fullName.toLowerCase()}`, field: 'fullName' }),
}
