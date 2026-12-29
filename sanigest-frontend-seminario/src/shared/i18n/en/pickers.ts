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
} satisfies Translation<typeof es>
