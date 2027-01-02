import { useRef } from 'react'

/**
 * `Idempotency-Key` of a creation: one key per form, so that a double submission or a retry after a 504 does not
 * duplicate the record. It is only renewed if, after a 400 (`rejected()`), the user sends different data: with the
 * same key the server would return the previous key's record or the same rejection.
 */
export function useIdempotencyKey() {
  const key = useRef<{ value: string; body: string; renewOnChange: boolean }>({ value: crypto.randomUUID(), body: '', renewOnChange: false })
  return {
    /** The key to send `body` with. */
    keyFor(body: unknown): string {
      const serialized = JSON.stringify(body)
      if (key.current.renewOnChange && serialized !== key.current.body) key.current.value = crypto.randomUUID()
      key.current.body = serialized
      key.current.renewOnChange = false
      return key.current.value
    },
    /** The server rejected the body (400): next time, if it changes, it goes with a new key. */
    rejected(): void {
      key.current.renewOnChange = true
    },
    /** Another attempt (e.g. after a 409): the next submission goes with a new key even if the body is the same. */
    renew(): void {
      key.current.value = crypto.randomUUID()
      key.current.renewOnChange = false
    },
  }
}
