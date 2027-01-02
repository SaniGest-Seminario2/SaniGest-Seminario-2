import type { ComponentType } from 'react'
import type { Permission } from '@/types/permissions'
import { RequirePermission } from './routeGuards'

/**
 * A screen whose code is downloaded the first time it is opened (`lazy` of the route). Meanwhile the previous one stays, with
 * `NavigationProgress` on top.
 */
export function lazyPage<Name extends string>(
  load: () => Promise<Record<Name, ComponentType>>, name: Name, permission?: Permission | readonly Permission[],
) {
  // A function and not `{ Component }`: with an object, React Router leaves the screen blank if the download fails.
  return async (): Promise<{ Component: ComponentType }> => {
    const Page: ComponentType = (await load())[name]
    return { Component: permission === undefined ? Page : () => <RequirePermission permission={permission}><Page /></RequirePermission> }
  }
}
