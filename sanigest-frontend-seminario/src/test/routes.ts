import type { ComponentType } from 'react'
import type { RouteObject } from 'react-router'
import { routes as onDemand } from '@/routers/router'

/** Downloads the code of every screen, so that a test finds it as soon as it navigates. The download has its own tests (`page.test.tsx`). */
async function loaded(route: RouteObject): Promise<RouteObject> {
  const { lazy, ...rest } = route
  const children = route.children && await Promise.all(route.children.map(loaded))
  return { ...rest, ...(await (lazy as (() => Promise<{ Component: ComponentType }>) | undefined)?.()), ...(children && { children }) } as RouteObject
}

export const routes = await Promise.all(onDemand.map(loaded))
