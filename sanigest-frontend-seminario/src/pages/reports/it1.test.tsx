// @vitest-environment jsdom
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { createIt1Handlers, mockPurchasesIt1, mockSalesIt1 } from '@/mocks/it1'
import { createTaxFilingHandlers } from '@/mocks/taxFilings'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'
import { SAVE_DRAFT } from '@/constants/reports'
import {
  ADJUSTMENT_BOTH, calculateIt1, entriesFormValues, entriesOf, STATE_EXCEEDS, type It1, type It1Entries, type PurchasesIt1, type SalesIt1,
} from '@/services/reports/it1'

const MONTH = '2026-11'

const calculateTestIt1 = ({ sales = {}, purchases = {}, entries = {} }: {
  sales?: Partial<SalesIt1>; purchases?: Partial<PurchasesIt1>; entries?: Partial<It1Entries>
} = {}) => {
  const all = { ...mockSalesIt1(MONTH), ...sales }
  return calculateIt1(all, { ...mockPurchasesIt1(MONTH), ...purchases }, { ...entriesOf(entriesFormValues(all)), ...entries })
}
const boxAmounts = (sections: It1['annex']) => Object.fromEntries(sections.flatMap((section) => section.boxes).map((section) => [section.box, section.amount]))
const paidBoxes = (it1: It1) => Object.fromEntries(it1.paid.boxes.map((box) => [box.box, box.columns]))

describe('IT-1 calculation', () => {
  it("follows the form's formulas", () => {
    const it1 = calculateTestIt1()
    const annex = boxAmounts(it1.annex)
    // The note of more than 30 days subtracts in box 4 and comes back in box 9.
    expect(annex).toMatchObject({ 4: '30000.00', 9: '10000.00', 11: '480000.00', 19: '560000.00', 24: '20000.00', 26: '480000.00', 33: '1080.00', 43: '10000.00' })
    const form = boxAmounts(it1.form)
    expect(form).toMatchObject({ 1: '480000.00', 4: '120000.00', 9: '120000.00', 10: '360000.00', 11: '300000.00', 12: '40000.00', 15: '20000.00' })
    expect(form).toMatchObject({ 16: '54000.00', 17: '6400.00', 20: '3600.00', 21: '64000.00', 25: '36450.00', 26: '27550.00', 27: '0.00' })
    expect(form).toMatchObject({ 30: '1080.00', 33: '26470.00', 34: '0.00', 38: '26470.00' })
    // What was withheld, with the base that gives that box.
    expect(form).toMatchObject({ 39: '7000.00', 43: '10000.00', 47: '2000.00', 50: '1260.00', 52: '540.00', 58: '360.00', 60: '2160.00', 68: '28630.00' })
  })

  it('splits the ITBIS paid and allows the proportional part according to the taxed sales', () => {
    const it1 = calculateTestIt1({ entries: { importItbis: '1000.00', importItbisProportional: '100.00' } })
    expect(it1.coefficient).toBe('75.00')
    expect(paidBoxes(it1)).toMatchObject({
      48: ['0.00', '270.00', '0.00', '270.00'], 50: ['27000.00', '5400.00', '1000.00', '33400.00'], 51: ['0.00', '0.00', '0.00', '0.00'],
      53: ['3600.00', '1800.00', '100.00', '5500.00'], 55: ['2700.00', '1350.00', '75.00', '4125.00'], 56: ['29700.00', '6750.00', '1075.00', '37525.00'],
    })
    expect(paidBoxes(calculateTestIt1({ sales: { mostlyServices: true } }))[51][3]).toBe('32400.00')
  })

  it('the example in the DGII instructions uses the unrounded coefficient', () => {
    const it1 = calculateTestIt1({
      sales: {
        fiscalCredit: { count: 1, amount: '2002000.00' }, consumer: { count: 0, amount: '0.00' }, creditNotes: { count: 0, amount: '0.00' },
        lateCreditNotes: { count: 0, amount: '0.00' }, exempt: '800000.00', taxed18: '1202000.00', taxed16: '0.00', assetSales: '0.00',
      },
      purchases: { proportional: { goods: '30960.00', services: '0.00' } },
    })
    expect(paidBoxes(it1)[55][0]).toBe('18588.37')
  })

  it('what is sold to special regimes is exempt by destination and does not reduce the proportionality', () => {
    const it1 = calculateTestIt1({ sales: { specialRegime: { count: 2, amount: '20000.00' }, government: { count: 1, amount: '0.00' }, exemptByDestination: '20000.00' } })
    expect(boxAmounts(it1.annex)).toMatchObject({ 6: '20000.00', 7: '0.00', 11: '500000.00' })
    expect(boxAmounts(it1.form)).toMatchObject({ 1: '500000.00', 4: '120000.00', 5: '20000.00', 9: '140000.00', 10: '360000.00' })
    expect(it1.coefficient).toBe('76.00')
  })

  it('a balance in favor carries over to the next month and the credits increase it', () => {
    const it1 = calculateTestIt1({ entries: { previousCredit: '20000.00', cardWithheld: '5000.00', compensations: '2000.00' } })
    expect(it1).toMatchObject({ due: '0.00', newCredit: '530.00', total: '2160.00' })
  })

  it('withdrawals are taxed at 18 % and count as operations', () => {
    const it1 = calculateTestIt1({ entries: { adjustmentCount: 2, adjustmentAmount: '1000.00' } })
    expect(boxAmounts(it1.annex)).toMatchObject({ 9: '11000.00', 11: '481000.00', 26: '481000.00' })
    expect(boxAmounts(it1.form)).toMatchObject({ 11: '301000.00', 10: '361000.00', 16: '54180.00' })
  })

  it('separates what the State withheld without changing the total', () => {
    expect(boxAmounts(calculateTestIt1({ entries: { stateWithheld: '80.00' } }).annex)).toMatchObject({ 29: '1000.00', 31: '80.00', 33: '1080.00' })
  })

  it('without sales nothing proportional is deducted, and it warns about negative values', () => {
    const none = { count: 0, amount: '0.00' }
    const empty = {
      fiscalCredit: none, consumer: none, specialRegime: none, government: none, creditNotes: none, lateCreditNotes: none, income: [], taxed18: '0.00', taxed16: '0.00', assetSales: '0.00',
      exempt: '0.00', exemptByDestination: '0.00',
    }
    const it1 = calculateTestIt1({ sales: empty })
    expect(it1).toMatchObject({ coefficient: '0.00', negative: false })
    expect(paidBoxes(it1)[55][3]).toBe('0.00')
    expect(calculateTestIt1({ sales: { ...empty, creditNotes: { count: 1, amount: '50.00' }, taxed18: '-50.00' } }).negative).toBe(true)
  })
})

const READ = ['REPORTS_READ', 'DGII_MODULES', 'FINANCE_READ', 'INVOICES_READ', 'PAYMENTS_READ', 'PURCHASES_READ', 'EXPENSES_READ']
const ALL = [...READ, 'REPORTS_EXPORT']

describe('IT-1 screen', () => {
  beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date('2026-12-15T15:00:00Z'))
    vi.stubEnv('VITE_FEATURE_REPORTS', 'true')
  })
  afterEach(() => {
    server.resetHandlers()
    vi.unstubAllEnvs()
    vi.useRealTimers()
  })
  afterAll(() => server.close())

  function setup(permissions: string[] = ALL, path = '/reports/it1') {
    server.use(
      permissionsHandler({ 1: permissions }),
      http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
      http.get(apiUrl('/users/me/companies'), () => ok([
        { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'OWNER', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
      ])),
      ...createIt1Handlers({ latencyMs: 0 }), ...createTaxFilingHandlers({ latencyMs: 0 }),
    )
    const store = makeStore()
    store.dispatch(tokenReceived('t'))
    store.dispatch(companySelected(1))
    const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [path] })
    render(<Provider store={store}><RouterProvider router={router} /></Provider>)
    return { user: userEvent.setup(), router }
  }

  const amountOf = (table: string, box: RegExp) =>
    within(within(screen.getByRole('table', { name: table })).getByRole('rowheader', { name: box }).closest('tr')!).getAllByRole('cell').at(-1)!.textContent

  it("shows the previous month's Anexo A and IT-1 with their notices", async () => {
    setup()
    expect(await screen.findByRole('heading', { name: 'Anexo A de noviembre de 2026' })).toBeTruthy()
    expect(amountOf('III. Liquidación', /^33/)).toBe('26,470.00')
    expect(amountOf('IX. ITBIS pagado', /^54/)).toBe('75.00 %')
    expect(screen.getByText(/a más tardar el 20\/12\/2026/)).toBeTruthy()
    expect(screen.getByText(/borradores con fecha de este mes/)).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Revisa el 606' }).getAttribute('href')).toBe('/reports/606?month=2026-11')
    expect(screen.queryByText(/El plazo para declarar/)).toBeNull()
  })

  it('recalculates while typing, saves and proposes the balance for the next month', async () => {
    const { user } = setup()
    await user.type(await screen.findByLabelText('Saldo a favor anterior'), '30000')
    expect(amountOf('III. Liquidación', /^34/)).toBe('3,530.00')
    expect(screen.getByText('Hay cambios sin guardar')).toBeTruthy()
    await user.click(screen.getByRole('button', { name: SAVE_DRAFT }))
    expect(await screen.findByText(/^Guardado el/)).toBeTruthy()

    await user.selectOptions(screen.getByLabelText('Mes'), '2026-12')
    expect(await screen.findByRole('heading', { name: 'IT-1 de diciembre de 2026' })).toBeTruthy()
    expect(screen.getByLabelText<HTMLInputElement>('Saldo a favor anterior').value).toBe('3,530.00')

    await user.selectOptions(screen.getByLabelText('Mes'), '2026-11')
    await waitFor(() => expect(screen.getByLabelText<HTMLInputElement>('Saldo a favor anterior').value).toBe('30,000.00'))
  })

  it('validates what was typed before saving', async () => {
    const { user } = setup()
    await user.type(await screen.findByLabelText('ITBIS retenido por el Estado'), '1080.01')
    await user.type(screen.getByLabelText('Retiros, muestras y faltantes: monto'), '10')
    await user.click(screen.getByRole('button', { name: SAVE_DRAFT }))
    expect(await screen.findByText(STATE_EXCEEDS)).toBeTruthy()
    expect(screen.getByText(ADJUSTMENT_BOTH)).toBeTruthy()
    expect(screen.queryByText(/^Guardado el/)).toBeNull()
  })

  it('without REPORTS_EXPORT it is visible but not writable', async () => {
    setup(READ)
    expect((await screen.findByLabelText('Saldo a favor anterior')).hasAttribute('disabled')).toBe(true)
    expect(screen.queryByRole('button', { name: SAVE_DRAFT })).toBeNull()
  })

  it('requires seeing sales and purchases', async () => {
    setup(ALL.filter((part) => part !== 'PURCHASES_READ'))
    expect(await screen.findByText(/Sin acceso/i)).toBeTruthy()
  })

  it('warns if the deadline passed', async () => {
    setup(ALL, '/reports/it1?month=2026-10')
    expect(await screen.findByText(/El plazo para declarar octubre de 2026 venció el 20\/11\/2026/)).toBeTruthy()
  })
})
