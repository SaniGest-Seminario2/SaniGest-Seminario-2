import type { ReactNode } from 'react'

/** What the shared components receive and the rest of the application prepares. */

/** `disabled`: it is seen but cannot be chosen (explain the reason in the field's `hint`). */
export type SelectOption = { value: string; label: string; disabled?: boolean }

export type DetailItem = { label: string; value: ReactNode }
