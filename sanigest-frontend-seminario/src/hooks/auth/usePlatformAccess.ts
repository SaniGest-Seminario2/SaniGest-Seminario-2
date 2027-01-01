import { useSelector } from 'react-redux'
import { selectPlatformAccess } from '@/services/auth/platformAccess'

export const usePlatformAccess = () => useSelector(selectPlatformAccess)
