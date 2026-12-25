export const NO_PAYMENTS = 'Aún no hay pagos registrados'
/** Toast tras registrar un pago. */
export const registeredToast = (number: string) => `Pago ${number} registrado`
/** "Compra de insumos +2": el concepto y cuántas líneas más tiene. */
export const conceptText = (concept: string, lineCount: number) => (lineCount > 1 ? `${concept} +${lineCount - 1}` : concept)
