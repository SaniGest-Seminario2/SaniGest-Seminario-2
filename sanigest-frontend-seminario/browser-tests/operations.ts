import { expect, type Locator, type Page } from '@playwright/test'
import { openModule, textPattern, test, totalOf } from './app.ts'

/** Of the demo data (`dev-seed/plan.py`): RD$ 325.00 with 18 % ITBIS. */
const PRODUCT = 'Resma de papel carta'
const PRICE_WITH_ITBIS = '383.50'
const CUSTOMER = 'Ana Martínez'
const SUPPLIER = 'Distribuidora Sol SRL'

type Texts = Parameters<typeof openModule>[1]

/** The company has two cash accounts, so the screen does not propose one. */
const payWith = (area: Page | Locator, texts: Texts) =>
  area.getByRole('combobox', { name: texts.common.account, exact: true }).selectOption({ label: texts.movements.accountName_GENERAL_CASH })

async function addProduct(page: Page, texts: Texts) {
  await openModule(page, texts, 'pos')
  await page.getByRole('textbox', { name: texts.pos.scanLabel }).fill(PRODUCT)
  await page.keyboard.press('Enter')
  await page.getByRole('list', { name: texts.pos.found }).getByRole('button', { name: PRODUCT }).click()
  await expect(page.getByRole('textbox', { name: textPattern(texts.pos.quantityOf, { name: PRODUCT }) })).toHaveValue('1')
}

async function sellInCash(page: Page, texts: Texts) {
  await addProduct(page, texts)
  await payWith(page, texts)
  await page.getByRole('textbox', { name: texts.pos.received }).fill('500')
  await page.getByRole('button', { name: textPattern(texts.pos.charge) }).click()
  await expect(page.getByRole('heading', { name: textPattern(texts.pos.recorded) })).toBeVisible()
}

/** Leaves a debt of RD$ 383.50 and returns the invoice's number, on the screen of the finished sale. */
async function sellOnCredit(page: Page, texts: Texts): Promise<string> {
  await addProduct(page, texts)
  await page.getByRole('button', { name: texts.pos.sellOnCredit }).click()
  const dialog = page.getByRole('dialog', { name: texts.pos.creditTitle })
  await dialog.getByRole('combobox', { name: texts.documents.customer }).selectOption({ label: CUSTOMER })
  await dialog.getByRole('button', { name: texts.pos.confirmCredit }).click()
  const title = page.getByRole('heading', { name: textPattern(texts.pos.recorded) })
  await expect(title).toBeVisible()
  return textPattern(texts.pos.recorded).exec(await title.innerText())![1]
}

/** Registers a purchase of 10 at RD$ 210.00: RD$ 2,478.00 with ITBIS. Returns its number. */
async function registerPurchase(page: Page, texts: Texts, condition: 'CASH' | 'CREDIT'): Promise<string> {
  const { purchases, documents } = texts
  await openModule(page, texts, 'purchases')
  await page.getByRole('link', { name: purchases.newAction }).click()
  await page.getByRole('combobox', { name: documents.supplier, exact: true }).selectOption({ label: SUPPLIER })
  // Two purchases of a supplier cannot have the same receipt.
  await page.getByRole('textbox', { name: documents.ncfLabel }).fill(`B01${String(Date.now()).slice(-8)}`)
  await page.getByRole('combobox', { name: documents.paymentCondition }).selectOption({ label: documents[`condition_${condition}`] })
  if (condition === 'CASH') await payWith(page, texts)
  const item = page.getByRole('group', { name: textPattern(purchases.itemNumber, { number: '1' }) })
  await item.getByRole('combobox', { name: texts.pickers.catalogItem }).selectOption({ label: PRODUCT })
  await item.getByRole('textbox', { name: documents.quantity }).fill('10')
  await expect(item.getByRole('textbox', { name: purchases.unitCostField })).toHaveValue('210.00')
  await page.getByRole('combobox', { name: purchases.reception }).selectOption({ label: purchases.reception_COMPLETE })
  await page.getByRole('button', { name: purchases.registerOperation }).click()
  await page.getByRole('dialog').getByRole('button', { name: purchases.registerOperation }).click()
  await expect(page.getByText(purchases.saved)).toBeVisible()
  await expect(totalOf(page, documents.total)).toContainText('2,478.00')
  return (await page.getByRole('main').getByText(/CMP-\d+/).first().innerText()).match(/CMP-\d+/)![0]
}

async function closeShift(page: Page, texts: Texts): Promise<void> {
  const { cash, common } = texts
  await page.getByRole('button', { name: cash.close }).click()
  const dialog = page.getByRole('dialog', { name: cash.closeTitle })
  const prompt = textPattern(cash.closePrompt)
  const expected = prompt.exec(await dialog.getByText(prompt).innerText())![1].replace(/[^\d.]/g, '')
  await dialog.getByRole('textbox', { name: cash.cashAmount }).fill(expected)
  await dialog.getByRole('button', { name: common.confirm }).click()
  await dialog.getByRole('button', { name: cash.confirmClose }).click()
  await expect(page.getByRole('status').getByText(cash.closedStatus)).toBeVisible()
}

test('sell', async ({ page, texts }) => {
  await sellInCash(page, texts)
  const result = page.getByLabel(texts.pos.result, { exact: true })
  await expect(totalOf(result, texts.documents.total)).toContainText(PRICE_WITH_ITBIS)
  await expect(totalOf(result, texts.pos.change)).toContainText('116.50')
})

test('collect', async ({ page, texts }) => {
  const invoice = await sellOnCredit(page, texts)
  await openModule(page, texts, 'receivables')
  await page.getByRole('searchbox').fill(invoice)
  const row = page.getByRole('row', { name: invoice })
  await expect(row).toContainText(PRICE_WITH_ITBIS)
  await row.getByRole('button', { name: texts.receivables.collect }).click()
  const dialog = page.getByRole('dialog', { name: texts.receivables.collect })
  await payWith(dialog, texts)
  await dialog.getByRole('button', { name: texts.receivables.collect }).click()
  await expect(page.getByText(textPattern(texts.receivables.collectionRecorded))).toBeVisible()
  await expect(row).toHaveCount(0)
})

test('buy', async ({ page, texts }) => {
  await registerPurchase(page, texts, 'CASH')
})

test('pay', async ({ page, texts }) => {
  const purchase = await registerPurchase(page, texts, 'CREDIT')
  await openModule(page, texts, 'payables')
  await page.getByRole('searchbox').first().fill(purchase)
  const row = page.getByRole('row', { name: purchase })
  await expect(row).toContainText('2,478.00')
  await row.getByRole('button', { name: texts.payables.pay }).click()
  const dialog = page.getByRole('dialog', { name: texts.payables.pay })
  await payWith(dialog, texts)
  await dialog.getByRole('button', { name: texts.payables.pay }).click()
  await expect(page.getByText(textPattern(texts.payables.paymentRecorded))).toBeVisible()
  await expect(row).toHaveCount(0)
})

test('issue a credit note', async ({ page, texts }) => {
  const { invoices, documents, pos } = texts
  await sellOnCredit(page, texts)
  await page.getByRole('link', { name: pos.viewInvoice }).click()
  await page.getByRole('button', { name: invoices.creditNote }).click()
  const dialog = page.getByRole('dialog', { name: textPattern(invoices.creditNoteFor) })
  await dialog.getByRole('button', { name: invoices.creditAll }).click()
  await dialog.getByRole('textbox', { name: documents.reason }).fill('Empaque dañado')
  await expect(totalOf(dialog, documents.noteTotal)).toContainText(PRICE_WITH_ITBIS)
  await dialog.getByRole('button', { name: invoices.issueNote }).click()
  await expect(page.getByText(invoices.creditNoteIssued)).toBeVisible()
})

test('close the shift', async ({ page, texts }) => {
  const { cash, common } = texts
  await openModule(page, texts, 'cash')
  const open = page.getByRole('button', { name: cash.open, exact: true })
  const close = page.getByRole('button', { name: cash.close, exact: true })
  await expect(open.or(close)).toBeEnabled()
  // A previous run that failed may have left it open.
  if (await close.isVisible()) await closeShift(page, texts)
  await open.click()
  const dialog = page.getByRole('dialog', { name: cash.openTitle })
  await dialog.getByRole('textbox', { name: cash.cashAmount }).fill('1000')
  await dialog.getByRole('button', { name: common.confirm }).click()
  await expect(close).toBeVisible()

  await sellInCash(page, texts)
  await openModule(page, texts, 'cash')
  await closeShift(page, texts)
  const result = page.getByRole('article', { name: cash.closingResult })
  await expect(totalOf(result, cash.expected)).toContainText('1,383.50')
  await expect(totalOf(result, cash.difference)).toHaveText(/^\D*0\.00$/)
})
