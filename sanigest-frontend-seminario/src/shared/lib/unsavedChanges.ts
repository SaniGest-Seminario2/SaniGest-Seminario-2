/**
 * Bridge between the form with unsaved changes (`UnsavedChangesDialog`) and the actions that leave the screen without
 * being just a navigation, such as changing company.
 */
type LeaveGuard = (action: () => void) => void

let guard: LeaveGuard | null = null

/** Registers the notice while there are changes; it returns the function that removes it. */
export function registerUnsavedGuard(next: LeaveGuard): () => void {
  guard = next
  return () => {
    if (guard === next) guard = null
  }
}

/** Runs `action` right away, or after confirming that the changes are discarded if there are any unsaved. */
export function runAfterUnsavedCheck(action: () => void): void {
  if (guard) guard(action)
  else action()
}

/** State of a navigation that must not ask again: it was already confirmed, or the changes were just saved. */
export const LEAVE_CONFIRMED = { leaveConfirmed: true } as const

export function isLeaveConfirmed(state: unknown): boolean {
  return (state as { leaveConfirmed?: unknown } | null)?.leaveConfirmed === true
}
