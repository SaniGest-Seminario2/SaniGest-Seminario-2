import { translator } from '@/shared/i18n'
import { WALK_IN_NAME } from '@/services/pos/walkInCustomer'

const t = translator('pos')
const doc = translator('documents')

export const notFound = (text: string) => t('nothingFound', { text })
export const CREDIT_TITLE = t('creditTitle')
export const NEEDS_NAME = t('needsName', { walkIn: WALK_IN_NAME })
export const DUE_BEFORE_TODAY = doc('pastDate')
export const alreadyRegistered = (name: string) => t('alreadyRegistered', { name })

export const POS_TITLE = t('title')
export const SCAN_LABEL = t('scanLabel')
export const EMPTY_CART = t('emptyCart')
export const NOT_ENOUGH = t('notEnough')
export const NO_SESSION = t('noSession')
export const EXPIRED_SESSION = t('expiredSession')
export const UNCERTAIN = t('uncertain')
export const PRICE_CHANGED = t('priceChanged')
export const OTHER_RECEIPTS_HINT = t('otherReceipts')
