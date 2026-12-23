/** "vencida hace 3 días" (en rojo bajo el vencimiento). */
export const overdueText = (days: number) => `vencida hace ${days} ${days === 1 ? 'día' : 'días'}`
