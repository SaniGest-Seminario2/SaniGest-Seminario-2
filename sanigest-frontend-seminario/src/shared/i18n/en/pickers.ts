import type es from '../es/pickers'
import type { Translation } from '../translation'

export default {
  selectCustomer: 'Select a customer',
  currentCustomer: 'Current customer',
  noCustomerAccess: 'You do not have permission to view customers.',
  searchCustomer: 'Search customer',
  customersFailed: 'We could not load the customers.',
  customerSearchPlaceholder: 'Search by name, ID or phone',
  catalogItem: 'Catalog product',
  selectItem: 'Select an item',
  currentItem: 'Current item',
  noCatalogAccess: 'You do not have permission to view the catalog.',
  outOfStock: '{{name}} (out of stock)',
  searchFor: 'Search {{what}}',
  searchCatalog: 'Search the catalog...',
  catalogFailed: 'We could not load the catalog.',

  mainSupplier: 'Main supplier',
  noSupplier: 'No supplier assigned',
  currentSupplier: 'Current supplier',
  inactiveSupplier: '{{name}} (inactive)',
  noSupplierAccess: "You don't have permission to view suppliers.",
  searchSupplier: 'Search supplier',
  searchSupplierPlaceholder: 'Search supplier...',
  suppliersFailed: "We couldn't load the suppliers.",
  searching: 'Searching…',
  noActiveSupplier: 'No active supplier matches the search.',
  suppliersPartly: 'In the list: {{shown}} of {{total}} active suppliers. Search by name to see others.',
  suppliersListed_one: 'In the list: {{count}} active supplier.',
  suppliersListed_other: 'In the list: {{count}} active suppliers.',
} satisfies Translation<typeof es>
