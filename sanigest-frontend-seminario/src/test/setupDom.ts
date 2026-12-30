import { cleanup } from '@testing-library/react'
import { afterEach } from 'vitest'

// Without `globals: true`, Testing Library does not register its automatic cleanup between tests.
afterEach(() => cleanup())

// jsdom has HTMLDialogElement but does not implement showModal()/close(). Minimal version: it opens and
// closes with the `open` attribute and emits `close`, which is what Modal uses. Modal itself manages the
// focus and Escape.
if (typeof HTMLDialogElement !== 'undefined' && typeof HTMLDialogElement.prototype.showModal !== 'function') {
  HTMLDialogElement.prototype.showModal = function showModal(this: HTMLDialogElement) {
    this.setAttribute('open', '')
  }
  HTMLDialogElement.prototype.show = HTMLDialogElement.prototype.showModal
  HTMLDialogElement.prototype.close = function close(this: HTMLDialogElement) {
    if (!this.hasAttribute('open')) return
    this.removeAttribute('open')
    this.dispatchEvent(new Event('close'))
  }
}
