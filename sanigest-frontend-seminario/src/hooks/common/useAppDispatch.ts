import type { ThunkDispatch, UnknownAction } from '@reduxjs/toolkit'
import { useDispatch } from 'react-redux'

/** Accepts thunks (`endpoint.initiate`) too. Typed without the store so that whoever dispatches does not depend on `app`. */
export const useAppDispatch = useDispatch.withTypes<ThunkDispatch<unknown, undefined, UnknownAction>>()
