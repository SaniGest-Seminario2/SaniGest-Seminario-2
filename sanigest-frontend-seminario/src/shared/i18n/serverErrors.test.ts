/// <reference types="node" />
import { readFileSync } from 'node:fs'
import { expect, it } from 'vitest'
import es from './es/server'

const CATALOG = new URL('../../../../SaniGest-Seminario-2/libraries/http-response/src/main/resources/error-messages.properties', import.meta.url)

/** A code missing here would be seen in Spanish in the English application (`en/server.ts` does not compile without it). */
it('los errores del servidor son los de su catálogo', () => {
  const lines = readFileSync(CATALOG, 'utf8').split(/\r?\n/).filter((line) => line !== '' && !line.startsWith('#'))
  const catalog = Object.fromEntries(lines.map((line) => {
    const at = line.indexOf('=')
    return [line.slice(0, at), line.slice(at + 1).replace(/\{(\w+)\*?\}/g, '{{$1}}')]
  }))
  expect(lines.length).toBeGreaterThan(200)
  expect(es).toEqual(catalog)
})
