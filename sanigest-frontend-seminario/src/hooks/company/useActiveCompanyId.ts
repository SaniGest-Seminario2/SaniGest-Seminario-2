import { useSelector } from 'react-redux'
import { selectActiveCompanyId } from '@/store/slices/activeCompanySlice'

/** Id of the active company, or null while none is selected. */
export const useActiveCompanyId = (): number | null => useSelector(selectActiveCompanyId)
