import { describe, expect, it } from 'vitest'
import { optionalPhone } from './fieldSchemas'

// Mismos casos que `DominicanPhoneTest.java`: ambas expresiones deben coincidir.
describe('optionalPhone', () => {
  it.each(['', '8095551234', '809-555-1234', '(829) 555-9876', '1 849 555 0000', '+1 (809) 555-1234', '+1 212 555 0100',
    '+34 912 345 678', '+57 (601) 555 1234'])('acepta "%s"', (phone) => {
    expect(optionalPhone.safeParse(phone).success).toBe(true)
  })

  it.each(['555-1234', '809-555-123', '809-555-12345', '212-555-0100', '819-555-1234', '(809 555-1234', '912 345 678',
    '+1 809 555', '+34 12', '+34 123456789012345678', '+34-------', 'abc'])('rechaza "%s"', (phone) => {
    expect(optionalPhone.safeParse(phone).success).toBe(false)
  })
})
