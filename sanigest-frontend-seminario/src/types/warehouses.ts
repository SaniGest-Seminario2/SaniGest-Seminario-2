import type { Schemas } from './api'

export type Warehouse = Schemas['WarehouseBody']
export type WarehouseInput = { code: string; name: string; address: string }
