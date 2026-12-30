import { translator } from '@/shared/i18n'

const t = translator('sales')
const common = translator('common')

export const BACK_TO_SALES = t('backToSales')
export const MOCK_LINK_HINT = t('mockLink')
export const NOT_A_SALE = t('notFound')
export const SALES_TITLE = t('title')
export const SALES_DESCRIPTION = t('description')
export const SEARCH_PLACEHOLDER = t('searchPlaceholder')
export const EMPTY = t('empty')
export const RANGE_ERROR = common('rangeError')
export const MOCK_BADGE = common('mockBadge')
export const EXPORT_LABEL = common('exportCsv')
export const EXPORT_FAILED = common('exportFailed')
