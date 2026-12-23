/** "vencida hace 3 días" (en rojo bajo el vencimiento). */
export const overdueText = (days: number) => `vencida hace ${days} ${days === 1 ? 'día' : 'días'}`
/** Toast tras registrar un cobro. */
export const registeredToast = (number: string) => `Cobro ${number} registrado`
