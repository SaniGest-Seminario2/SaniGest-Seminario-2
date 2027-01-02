// @vitest-environment jsdom
import { cleanup, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { initAuth } from '@/services/auth/keycloak'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { initialCompanySettings } from '@/test/companySettingsBackend'
import { InvitationLanding } from '@/components/invitations/InvitationLanding'
import { actionText, type PlatformActionCode } from '@/types/platform'
import type { SubscriptionBody } from '@/types/subscription'
import { CAPABILITIES, createAssistantHandlers } from '@/mocks/assistant'
import { createIt1Handlers } from '@/mocks/it1'
import { createMonthClosingHandlers } from '@/mocks/monthClosing'
import { createReport606Handlers } from '@/mocks/report606'
import { createSalesTaxReportHandlers } from '@/mocks/salesTaxReports'
import { createTaxFilingHandlers } from '@/mocks/taxFilings'
import { leftInSpanish } from '@/test/english'
import { apiUrl, ok, server } from '@/test/server'

/** Company, team, invitations, subscription, platform, clients and assistant in English; what is saved, in Spanish. */

// The language is set when the modules load: it is chosen before the `import`s.
vi.hoisted(() => {
  for (const flag of ['ENGLISH', 'COMPANY_SETTINGS', 'REPORTS', 'ASSISTANT']) vi.stubEnv(`VITE_FEATURE_${flag}`, 'true')
  localStorage.setItem('sanigest.language', 'en-US')
})
vi.mock('@/services/auth/keycloak', () => ({
  initAuth: vi.fn(), login: vi.fn(), logout: vi.fn(), signIn: vi.fn(async () => { throw new Error('offline') }), loginWithCode: vi.fn(),
}))

const NOW = new Date('2026-12-23T15:00:00Z')
const SOON = '2026-12-28T15:00:00Z'
const INVITATION_ID = '3f1c2a4e-8b7d-4c6a-9e5f-1a2b3c4d5e6f'
const PERMISSIONS = [
  'ASSISTANT_USE', 'COMPANY_READ', 'COMPANY_SETTINGS_READ', 'DGII_MODULES', 'COMPANY_SETTINGS_UPDATE', 'COMPANY_OWNERSHIP_TRANSFER', 'SUBSCRIPTION_READ', 'SUBSCRIPTION_MANAGE',
  'AUDIT_READ', 'MEMBERS_READ', 'MEMBERS_INVITE', 'MEMBERS_UPDATE_ROLE', 'MEMBERS_UPDATE_STATUS', 'MEMBERS_REMOVE',
  'INVITATIONS_READ', 'INVITATIONS_REVOKE', 'INVITATIONS_RESEND',
]
const createToken = (claims: object) => `h.${btoa(JSON.stringify(claims))}.s`
const PLATFORM = createToken({ realm_access: { roles: ['PLATFORM_ADMIN'] }, amr: ['otp'] })

const ME = { id: 'u1', firstName: 'Ana', lastName: 'Lora', email: 'ana@example.com', locale: 'en-US' }
const COMPANY = {
  id: 1, name: 'Colmado Uno', legalName: 'Colmado Uno SRL', taxId: '131234567', companyType: 'PERSONA_JURIDICA', economicActivity: 'COMERCIO',
  email: 'uno@example.com', country: 'DO', province: 'Azua', municipality: 'Azua', address: 'Duarte 1', currency: 'DOP', ownerId: 'u1',
}
const MEMBER = { membershipId: 'm2', companyId: 1, userId: 'u2', role: 'CASHIER', status: 'ACTIVE', joinedAt: SOON, updatedAt: SOON, firstName: 'Luis', lastName: 'Mota', email: 'luis@example.com' }
const INVITATION = {
  id: 'i1', companyId: 1, email: 'eva@example.com', role: 'CASHIER', status: 'PENDING', invitedBy: 'u1', createdAt: '2026-12-22T15:00:00Z', expiresAt: SOON,
  updatedAt: null, resendCount: 1, lastSentAt: '2026-12-22T15:00:00Z', acceptedAt: null, acceptedBy: null, revokedAt: null, revokedBy: null, declinedAt: null, declinedBy: null,
}
const SUBSCRIPTION: SubscriptionBody = {
  companyId: 1, plan: 'PRO', nextPlan: 'PRO', status: 'TRIAL', periodEnd: SOON, graceUntil: SOON, autoRenew: false, card: null, paymentsAvailable: true,
  currency: 'DOP', payments: [{ id: 'p1', plan: 'BASIC', amount: '1500.00', currency: 'DOP', approved: false, declineReason: null, createdAt: SOON }],
  activeUsers: 5, assistantQuestionsUsed: 12, upgradePrice: null, complimentary: false, suspensionReason: null,
  plans: [
    { code: 'BASIC', price: '1500.00', maxUsers: 3, maxInvoicesPerMonth: 300, assistantQuestionsPerMonth: 30 },
    { code: 'PRO', price: '3500.00', maxUsers: 15, maxInvoicesPerMonth: 2000, assistantQuestionsPerMonth: 500 },
  ],
}
const PLATFORM_COMPANY = {
  companyId: 2, name: 'Comercial Demo', taxId: '401007551', plan: 'BASIC', status: 'TRIAL', periodEnd: SOON, blockedAt: SOON, autoRenew: false, failedRenewals: 1,
  users: { used: 3, max: 3 }, invoices: { used: null, max: 2000 }, assistantQuestions: { used: 4, max: 30 }, lastActivity: null, createdAt: SOON,
  complimentary: false, paid: false,
}
const PAYMENT = SUBSCRIPTION.payments[0]
const AUDIT_ENTRIES = [
  {
    id: 'e1', occurredAt: SOON, actorUserId: 'u1', actorName: 'Ana Lora', action: 'UPDATED', documentType: 'SALES_INVOICE', documentId: INVITATION_ID,
    documentNumber: 'FAC-000001', targetUserId: null, targetName: null, reason: null, omittedChanges: 2, changes: [
      { field: 'status', before: 'DRAFT', after: 'ISSUED' }, { field: 'total', before: '50000.00', after: '45000.00' },
      { field: 'lines.p1', before: 'Laptop | 2 x 100.00 | +18%', after: 'Laptop | 1 x 100.00 | -10% | +18%' }, { field: 'email', before: null, after: null },
    ],
  },
  {
    id: 'e2', occurredAt: SOON, actorUserId: null, actorName: null, action: 'COMPANY_MODULE_CHANGED', documentType: 'MODULE', documentId: 'POS',
    documentNumber: null, targetUserId: null, targetName: null, reason: null, omittedChanges: 0, changes: [{ field: 'enabled', before: null, after: 'true' }],
  },
]
const createPage = (items: unknown[]) => ({ items, page: 0, size: 20, totalElements: items.length, totalPages: 1 })

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(NOW)
})
afterEach(() => {
  cleanup()
  server.resetHandlers()
  sessionStorage.clear()
  localStorage.setItem('sanigest.language', 'en-US')
  vi.useRealTimers()
})
afterAll(() => { server.close(); vi.unstubAllEnvs(); localStorage.clear() })

type Options = { accessToken?: string; subscription?: Partial<SubscriptionBody>; readOnly?: boolean; invitations?: unknown[]; accountant?: boolean }

function openScreen(path: string, { accessToken = 't', subscription, readOnly = false, invitations = [], accountant = false }: Options = {}) {
  const bodies: Record<string, unknown>[] = []
  const captureBody = async (request: Request) => { bodies.push(await request.json() as Record<string, unknown>) }
  vi.mocked(initAuth).mockImplementation(async (store) => { store.dispatch(tokenReceived(accessToken)); return true })
  const companies = (accountant ? [1, 2] : [1]).map((companyId) => ({
    companyId, companyName: `Colmado ${companyId}`, membershipId: `m-${companyId}`, role: accountant ? 'ACCOUNTANT' : 'OWNER', membershipStatus: 'ACTIVE', joinedAt: SOON, country: 'DO',
  }))
  server.use(
    http.post(apiUrl('/users/me/bootstrap'), () => ok(ME)),
    http.get(apiUrl('/users/me'), () => ok(ME)),
    http.get(apiUrl('/users/me/companies'), () => ok(companies)),
    http.get(apiUrl('/users/me/invitations'), () => ok(invitations)),
    http.get(apiUrl('/companies/:id/permissions/me'), ({ params }) =>
      ok({ companyId: Number(params.id), membershipId: 'm1', role: accountant ? 'ACCOUNTANT' : 'OWNER', permissions: PERMISSIONS, readOnly })),
    http.get(apiUrl('/companies/1'), () => ok(COMPANY)),
    http.post(apiUrl('/companies'), async ({ request }) => { await captureBody(request); return ok(COMPANY, 201) }),
    http.get(apiUrl('/companies/1/settings'), () => ok(initialCompanySettings(1))),
    http.get(apiUrl('/companies/1/modules'), () => ok([
      ...['CUSTOMERS', 'PRODUCTS', 'SALES', 'PURCHASES', 'CASH_AND_BANKS', 'TAXES', 'REPORTS'].map((module) => ({ module, enabled: true, locked: true, plan: 'BASIC', requirements: [] })),
      ...['POS', 'WAREHOUSES', 'ASSISTANT'].map((module) => ({ module, enabled: true, locked: false, plan: 'PRO', requirements: [] })),
    ])),
    http.get(apiUrl('/companies/1/audit'), () => ok(createPage(AUDIT_ENTRIES))),
    http.get(apiUrl('/companies/1/members'), () => ok(createPage([MEMBER]))),
    http.get(apiUrl('/companies/1/members/u2'), () => ok(MEMBER)),
    http.get(apiUrl('/companies/1/invitations'), () => ok(createPage([INVITATION]))),
    http.get(apiUrl('/companies/1/invitations/i1'), () => ok(INVITATION)),
    http.get(apiUrl('/companies/1/subscription'), () => ok({ ...SUBSCRIPTION, ...subscription })),
    http.get(apiUrl('/companies/1/fiscal-sequences'), () => ok({
      sequences: [
        { series: 'B01', next: 5, rangeEnd: 90, expiresOn: '2027-12-31' }, { series: 'B02', next: 11, rangeEnd: 10, expiresOn: null },
        { series: 'E31', next: 1, rangeEnd: null, expiresOn: null },
      ],
      electronicAvailable: true, simulatedResult: 'ACCEPTED',
      voids: [{ id: 'v1', series: 'B01', from: 1, to: 4, reason: 'Lost', createdBy: 'Ana', createdAt: SOON, status: null, message: null, dgiiType: '10' }],
    })),
    http.get(apiUrl('/platform/summary'), () => ok({
      currency: 'DOP', statuses: { ACTIVE: 7, TRIAL: 5, PAST_DUE: 1, READ_ONLY: 2, CANCELED: 0, SUSPENDED: 0 }, expectedMonthly: '19500.00',
      months: [{ month: '2026-12', newCompanies: 3, cancellations: 0, collected: '12500.00' }], finishedTrials: 8, convertedTrials: 6, endingTrials: 2, failedRenewals: 1,
    })),
    http.get(apiUrl('/platform/companies'), () => ok(createPage([PLATFORM_COMPANY]))),
    http.post(apiUrl('/platform/companies/2/open'), () => ok({ company: PLATFORM_COMPANY, legalName: 'Demo SRL', email: 'demo@example.com', payments: [PAYMENT] })),
    http.get(apiUrl('/platform/payments'), () => ok(createPage([{ companyId: 2, companyName: 'Comercial Demo', payment: PAYMENT }]))),
    http.get(apiUrl('/platform/accesses'), () => ok(createPage([
      { id: 'a1', occurredAt: SOON, actorEmail: 'ana@example.com', action: 'COMPANY_OPENED', companyId: 2, companyName: 'Comercial Demo', reason: 'Check' },
    ]))),
    ...createReport606Handlers({ latencyMs: 0 }), ...createSalesTaxReportHandlers({ latencyMs: 0 }), ...createIt1Handlers({ latencyMs: 0 }),
    ...createMonthClosingHandlers({ latencyMs: 0 }), ...createTaxFilingHandlers({ latencyMs: 0 }), ...createAssistantHandlers({ latency: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived(accessToken))
  if (path.startsWith('/team') || path === '/companies/plan') store.dispatch(companySelected(1))
  render(<Provider store={store}><RouterProvider router={createMemoryRouter(routes, { initialEntries: [path] })} /></Provider>)
  return bodies
}
const clickButton = async (name: string | RegExp) => userEvent.click((await screen.findAllByRole('button', { name }))[0])

/** What `leftInSpanish` does not see: sentences with data. Province names and the examples are in Spanish. */
const SPANISH_WORDS = /[¿¡áéíóúñ]|\b(?:de|del|el|la|los|las|para|con|sin|tu|una?|por|hasta|desde|que|se|más)\b/i
const DATA = [/Ferretería El Progreso/, /Gracias por su compra/, /^http/]
function findUntranslated(): string[] {
  const texts: string[] = []
  document.querySelectorAll('body *:not(option):not(script):not(style)').forEach((element) => {
    element.childNodes.forEach((childNode) => { if (childNode.nodeType === Node.TEXT_NODE) texts.push(childNode.textContent ?? '') })
    for (const name of ['aria-label', 'placeholder', 'title']) texts.push(element.getAttribute(name) ?? '')
  })
  return texts.filter((text) => SPANISH_WORDS.test(text.replace(/cédula/gi, '')) && !DATA.some((data) => data.test(text)))
}
const expectEnglish = async () => {
  await vi.waitFor(() => expect(document.querySelector('[class*=keleton], [class*=spinner]')).toBeNull())
  expect([...leftInSpanish(), ...findUntranslated()]).toEqual([])
}

it.each<[string, string | RegExp, Options?]>([
  ['/team/company', 'General information'],
  ['/team/company', 'Transfer ownership'],
  ['/team/settings', 'Company settings'],
  ['/team/modules', 'Modules'],
  ['/team/receipts', 'Electronic invoicing test environment'],
  ['/team/members', 'Company users'],
  ['/team/invitations', 'Invitations'],
  ['/team/audit', 'Company and team'],
  ['/team/subscription', 'My subscription'],
  ['/team/subscription', 'My subscription', { subscription: { status: 'ACTIVE', autoRenew: true, plan: 'BASIC', nextPlan: 'BASIC', upgradePrice: '900.00', card: { brand: 'Visa', last4: '4242' } } }],
  ['/team/subscription', 'My subscription', { subscription: { status: 'SUSPENDED', suspensionReason: 'Misuse.' }, readOnly: true }],
  ['/team/subscription', 'My subscription', { subscription: { status: 'READ_ONLY' }, readOnly: true }],
  ['/team/subscription', 'My subscription', { subscription: { status: 'PAST_DUE' } }],
  ['/team/subscription', 'My subscription', { subscription: { complimentary: true, status: 'ACTIVE' } }],
  ['/companies/plan', '5-day free trial'],
  ['/companies/plan', 'Plans', { subscription: { status: 'READ_ONLY' } }],
  ['/companies/new', 'Register your company'],
  ['/welcome', 'Welcome to SaniGest!', { invitations: [{ invitationId: INVITATION_ID, companyId: 3, companyName: 'Colmado Tres', role: 'CASHIER', createdAt: SOON, expiresAt: SOON }] }],
  ['/invitations', 'My invitations'],
  ['/invitations/accept', 'Join your team'],
  ['/clients', 'My clients', { accountant: true }],
  ['/platform/summary', 'Last six months', { accessToken: PLATFORM }],
  ['/platform/companies', 'Companies', { accessToken: PLATFORM }],
  ['/platform/subscriptions', 'Subscriptions and billing', { accessToken: PLATFORM }],
  ['/platform/subscriptions?view=TRIAL_ENDING', 'Subscriptions and billing', { accessToken: PLATFORM }],
  ['/platform/accesses', 'Access log', { accessToken: PLATFORM }],
  ['/platform/summary', 'Verification code required', { accessToken: createToken({ realm_access: { roles: ['PLATFORM_ADMIN'] }, amr: ['pwd'] }) }],
])('%s is in English: %s', async (path, title, options) => {
  openScreen(path, options)
  expect((await screen.findAllByRole('heading', { name: title })).length).toBeGreaterThan(0)
  await expectEnglish()
})

it('registering a company: errors in English and the usual values', async () => {
  const bodies = openScreen('/companies/new')
  await clickButton('Register company')
  expect((await screen.findAllByText('Required')).length).toBeGreaterThan(3)
  await expectEnglish()
  await userEvent.type(screen.getByRole('textbox', { name: /Trade name/ }), 'Colmado Uno')
  await userEvent.type(screen.getByRole('textbox', { name: /RNC or cédula/ }), '131234567')
  await userEvent.selectOptions(screen.getByRole('combobox', { name: /Business activity/ }), 'Services')
  expect(within(screen.getByRole('combobox', { name: /Company type/ })).getAllByRole('option').map((option) => option.textContent)).toEqual(['Company', 'Individual'])
  await userEvent.type(screen.getByRole('textbox', { name: /Company email/ }), 'uno@example.com')
  await userEvent.selectOptions(screen.getByRole('combobox', { name: /Province/ }), 'Azua')
  await userEvent.selectOptions(screen.getByRole('combobox', { name: /Municipality/ }), 'Azua')
  await userEvent.clear(screen.getByRole('textbox', { name: /RNC or cédula/ }))
  await userEvent.type(screen.getByRole('textbox', { name: /RNC or cédula/ }), '401007551')
  await clickButton('Register company')
  await vi.waitFor(() => expect(bodies).toHaveLength(1))
  expect(bodies[0]).toMatchObject({ companyType: 'PERSONA_JURIDICA', economicActivity: 'SERVICIOS', province: 'Azua', currency: 'DOP' })
})

it('settings: options, tabs with changes and errors in English', async () => {
  openScreen('/team/settings?section=general')
  await clickButton('Edit')
  const language = screen.getByRole('combobox', { name: /Language/ })
  expect(within(language).getAllByRole('option').map((option) => option.textContent)).toEqual(['Spanish', 'English'])
  expect(screen.getByText(/^For the application, unless a user chose another one/)).toBeTruthy()
  const start = screen.getByRole('combobox', { name: /Fiscal year start/ })
  expect(within(start).getAllByRole('option').map((option) => option.textContent)).toEqual(['January', 'April', 'July', 'October'])
  expect(within(screen.getByRole('combobox', { name: /Decimals/ })).getAllByRole('option').map((option) => option.textContent))
    .toEqual(['No decimals', '1 decimal', '2 decimals', '3 decimals', '4 decimals'])
  await userEvent.selectOptions(start, 'April')
  expect(screen.getByRole('tab', { name: 'General (with unsaved changes)' })).toBeTruthy()
  await userEvent.click(screen.getByRole('tab', { name: 'Documents' }))
  await userEvent.clear(screen.getByRole('textbox', { name: /Quote prefix/ }))
  await userEvent.type(screen.getByRole('textbox', { name: /Quote prefix/ }), 'A_')
  await clickButton('Save settings')
  expect(await screen.findByText('Only capital letters, numbers and hyphens')).toBeTruthy()
  await expectEnglish()
})

it('fiscal receipts: load a range and void numbers', async () => {
  openScreen('/team/receipts')
  expect(await screen.findByText('B01 · Tax credit')).toBeTruthy()
  expect(screen.getByText('10 · Lost or stolen receipt books')).toBeTruthy()
  await clickButton('Load range')
  expect(screen.getByRole('dialog', { name: 'Range B01 · Tax credit' })).toBeTruthy()
  expect(screen.getByText(/^If you won’t use the ones left \(5 to 90\)/)).toBeTruthy()
  await expectEnglish()
  await clickButton('Cancel')
  await clickButton('Void unused')
  expect(screen.getByRole('dialog', { name: 'Void B01 numbers · Tax credit' })).toBeTruthy()
  expect(screen.getByRole('option', { name: '09 · Business closure' }).getAttribute('value')).toBe('09')
  await expectEnglish()
})

it('the actions on a member and on an invitation are in English', async () => {
  openScreen('/team/members')
  for (const [action, title] of [
    ['Change role', 'Change role'], ['Suspend', 'Suspend member'], ['Remove access', 'Remove access'], ['Transfer ownership', 'Transfer ownership'],
  ]) {
    await clickButton('View details')
    expect(await screen.findByText('Last updated')).toBeTruthy()
    await expectEnglish()
    await clickButton(action)
    expect(await screen.findByRole('dialog', { name: title })).toBeTruthy()
    await expectEnglish()
    await clickButton('Cancel')
  }
  await clickButton('+ Invite user')
  await clickButton('Send invitation')
  expect(await screen.findByText('Required')).toBeTruthy()
  await expectEnglish()
  cleanup()

  openScreen('/team/invitations')
  await clickButton('View details')
  expect(await screen.findByText('1 of 5')).toBeTruthy()
  await expectEnglish()
  await clickButton('Close')
  for (const action of ['Resend', 'Revoke invitation']) {
    await clickButton(action)
    await expectEnglish()
    await clickButton('Cancel')
  }
})

it('the detail of an action in the audit log is in English', async () => {
  openScreen('/team/audit')
  await clickButton('View details')
  const dialog = await screen.findByRole('dialog', { name: 'Changed' })
  expect(within(dialog).getByText('Line: Laptop')).toBeTruthy()
  expect(within(dialog).getByText('1 × RD$ 100.00 · 10% discount · ITBIS 18%')).toBeTruthy()
  expect(within(dialog).getByText('2 more changes were too long to save.')).toBeTruthy()
  await expectEnglish()
})

it('pay for a plan with the test card and write to SaniGest', async () => {
  server.use(http.post(apiUrl('/companies/1/subscription/checkouts'), () => ok(
    { checkoutId: 'c1', plan: 'BASIC', amount: '1500.00', currency: 'DOP', provider: 'SIMULATED', expiresAt: SOON, upgrade: false }, 201)))
  openScreen('/team/subscription')
  await clickButton('Pay for Basic plan')
  const dialog = await screen.findByRole('dialog', { name: 'Pay subscription' })
  expect(within(dialog).getByText('Visa ending in 4242')).toBeTruthy()
  expect(dialog.textContent).toContain('Basic plan: RD$ 1,500.00 per month.')
  await expectEnglish()
  cleanup()
  openScreen('/team/subscription', { subscription: { status: 'SUSPENDED', suspensionReason: 'Misuse' }, readOnly: true })
  await clickButton('Contact SaniGest')
  expect(await screen.findByText('Tell us what happened. We’ll reply to ana@example.com.')).toBeTruthy()
  await expectEnglish()
})

it("a company's detail page in the platform panel and its actions", async () => {
  openScreen('/platform/companies/2', { accessToken: PLATFORM })
  await screen.findByRole('heading', { name: 'Why do you need to see this company?' })
  await expectEnglish()
  await userEvent.type(screen.getByRole('textbox', { name: /Reason/ }), 'Check the plan')
  await clickButton('View record')
  await screen.findByRole('heading', { name: 'Latest payments' })
  await expectEnglish()
  for (const action of ['Extend the trial', 'Give Pro free of charge', 'Suspend company']) {
    await clickButton(action)
    expect(await screen.findByRole('dialog', { name: action })).toBeTruthy()
    await expectEnglish()
    await clickButton('Cancel')
  }
})

it('every action in the access log is a full sentence', () => {
  const describeAction = (action: PlatformActionCode, companyName: string | null) => actionText({ action, companyName })
  expect(describeAction('SUMMARY_VIEWED', null)).toBe('Viewed the summary')
  expect(describeAction('TRIAL_EXTENDED', 'Demo')).toBe('Extended the trial of Demo')
})

it('accepting an invitation without ticking the checkbox says so in English', async () => {
  openScreen('/invitations', { invitations: [{ invitationId: INVITATION_ID, companyId: 3, companyName: 'Colmado Tres', role: 'CASHIER', createdAt: SOON, expiresAt: SOON }] })
  await clickButton('Decline')
  expect(await screen.findByText('Decline the invitation from Colmado Tres? You won’t be able to accept it later.')).toBeTruthy()
  await expectEnglish()
  await clickButton('Cancel')
  await clickButton('Accept')
  await clickButton('Accept invitation')
  expect(await screen.findByText('You must check the box to accept the invitation.')).toBeTruthy()
  expect(await screen.findByText('Role: Cashier')).toBeTruthy()
  await expectEnglish()
})

it('the entry from the invitation email is in English', async () => {
  render(<InvitationLanding />)
  await clickButton('Create account')
  expect(await screen.findByText(/^We couldn’t connect to the sign-in service/)).toBeTruthy()
  await expectEnglish()
})

it('the assistant is in English; the server writes its questions and answers', async () => {
  const languages: unknown[] = []
  openScreen('/team/company')
  server.use(
    http.get(apiUrl('/companies/1/assistant/capabilities'), ({ request }) => {
      languages.push(new URL(request.url).searchParams.get('language'))
      return ok(CAPABILITIES)
    }),
    http.post(apiUrl('/companies/1/assistant/ask'), async ({ request }) => {
      languages.push((await request.json() as { language?: string }).language)
      return ok({ answer: 'You sold RD$ 10.00.', outcome: 'ANSWERED', links: [], suggestions: [] })
    }),
  )
  await clickButton('Assistant')
  const panel = await screen.findByRole('dialog', { name: 'Assistant' })
  expect(await within(panel).findByText(/^Hi\. I answer questions/)).toBeTruthy()
  expect(within(panel).getByPlaceholderText('Type your question…')).toBeTruthy()
  expect(within(panel).getByText(/^Answers come from a third-party AI/)).toBeTruthy()
  await clickButton('What can I ask?')
  expect(within(panel).getByText('With your role you can ask about:')).toBeTruthy()
  await userEvent.type(within(panel).getByLabelText('Your question'), 'Sales?{Enter}')
  expect(await within(panel).findByText('You sold RD$ 10.00.')).toBeTruthy()
  expect(languages).toEqual(['en-US', 'en-US'])
})
