/** Textos de la pestaña Configuración (los tests los reutilizan). */
export const MESSAGES = {
  notAvailable: 'La configuración aún no está disponible para esta empresa.',
  /** Se agrega al subtítulo solo con el mock activo (texto de la maqueta). */
  saved: 'Configuración guardada',
  conflict: 'Otro usuario guardó la configuración mientras la editabas.',
  forbidden: 'No tienes permiso para cambiar la configuración.',
  uncertain: 'No pudimos confirmar si se guardó. Recargamos la configuración para que verifiques',
} as const
