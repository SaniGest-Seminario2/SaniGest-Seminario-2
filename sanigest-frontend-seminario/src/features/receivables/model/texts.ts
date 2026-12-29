export { overdueText } from '@/features/shared-ledger/model/texts'
/** Toast tras registrar un cobro. */
export const registeredToast = (number: string) => `Cobro ${number} registrado`

/** A dónde va el efectivo de un cobro. */
export const inShift = (number: string) => `Este efectivo se sumará a tu turno de caja ${number}.`
export const NO_SHIFT = 'No tienes un turno de caja abierto: este efectivo no entrará en ningún arqueo.'
export const BEFORE_SHIFT = 'La fecha es anterior a tu turno de caja: este efectivo no entrará en su arqueo.'
