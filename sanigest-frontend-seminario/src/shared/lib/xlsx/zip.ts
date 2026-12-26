/**
 * Lo mínimo de ZIP para leer y escribir un `.xlsx` sin dependencias: descomprime con el `DecompressionStream` del
 * navegador y escribe sin comprimir (las plantillas ocupan pocos KB).
 */

/** Un archivo que no es un `.xlsx` legible. `message` es apto para mostrar. */
export class XlsxError extends Error {}

export const NOT_XLSX = 'No pudimos leer el archivo. Debe ser un libro de Excel (.xlsx).'
export const TOO_BIG = 'El archivo tiene demasiado contenido. Divídelo en varios más pequeños.'

/** Por parte descomprimida: un ZIP pequeño puede ocupar gigas al abrirlo. */
const MAX_INFLATED_BYTES = 30 * 1024 * 1024
const LOCAL_HEADER = 0x04034b50
const CENTRAL_HEADER = 0x02014b50
const END_OF_DIRECTORY = 0x06054b50
const END_SIZE = 22

const decoder = new TextDecoder()
const encoder = new TextEncoder()

type ZipEntry = { method: number; compressedSize: number; offset: number }

/** Lee el texto de una parte del ZIP; `null` si no existe. */
export type ZipReader = (name: string) => Promise<string | null>

export function openZip(buffer: ArrayBuffer): ZipReader {
  const view = new DataView(buffer)
  let entries: Map<string, ZipEntry>
  try {
    entries = readDirectory(view)
  } catch (error) {
    // Un desplazamiento fuera del archivo: está truncado o no es un ZIP.
    throw error instanceof XlsxError ? error : new XlsxError(NOT_XLSX)
  }
  return async (name) => {
    const entry = entries.get(name)
    if (!entry) return null
    try {
      if (view.getUint32(entry.offset, true) !== LOCAL_HEADER) throw new XlsxError(NOT_XLSX)
      const start = entry.offset + 30 + view.getUint16(entry.offset + 26, true) + view.getUint16(entry.offset + 28, true)
      const data = new Uint8Array(buffer, start, entry.compressedSize)
      if (entry.method === 0) return decoder.decode(data)
      if (entry.method === 8) return decoder.decode(await inflate(data))
    } catch (error) {
      if (error instanceof XlsxError) throw error
    }
    throw new XlsxError(NOT_XLSX)
  }
}

function readDirectory(view: DataView): Map<string, ZipEntry> {
  let end = view.byteLength - END_SIZE
  while (end >= 0 && view.getUint32(end, true) !== END_OF_DIRECTORY) end--
  if (end < 0) throw new XlsxError(NOT_XLSX)
  const entries = new Map<string, ZipEntry>()
  let at = view.getUint32(end + 16, true)
  for (let i = view.getUint16(end + 10, true); i > 0; i--) {
    if (view.getUint32(at, true) !== CENTRAL_HEADER) throw new XlsxError(NOT_XLSX)
    const nameLength = view.getUint16(at + 28, true)
    entries.set(decoder.decode(new Uint8Array(view.buffer, at + 46, nameLength)), {
      method: view.getUint16(at + 10, true),
      compressedSize: view.getUint32(at + 20, true),
      offset: view.getUint32(at + 42, true),
    })
    at += 46 + nameLength + view.getUint16(at + 30, true) + view.getUint16(at + 32, true)
  }
  return entries
}

async function inflate(data: Uint8Array<ArrayBuffer>): Promise<Uint8Array> {
  const stream = new DecompressionStream('deflate-raw')
  const writer = stream.writable.getWriter()
  // Un dato corrupto también rechaza la lectura, que es donde se atiende.
  writer.write(data).catch(() => {})
  writer.close().catch(() => {})
  const reader = stream.readable.getReader()
  const chunks: Uint8Array[] = []
  let size = 0
  for (;;) {
    const { done, value } = await reader.read()
    if (done) break
    size += value.length
    if (size > MAX_INFLATED_BYTES) {
      reader.cancel().catch(() => {})
      throw new XlsxError(TOO_BIG)
    }
    chunks.push(value)
  }
  const result = new Uint8Array(size)
  let offset = 0
  for (const chunk of chunks) {
    result.set(chunk, offset)
    offset += chunk.length
  }
  return result
}

const CRC_TABLE = Uint32Array.from({ length: 256 }, (_, n) => {
  let c = n
  for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1
  return c
})

function crc32(data: Uint8Array): number {
  let crc = 0xffffffff
  for (const byte of data) crc = CRC_TABLE[(crc ^ byte) & 0xff] ^ (crc >>> 8)
  return (crc ^ 0xffffffff) >>> 0
}

/** Nombres (ASCII) y contenido → el archivo ZIP. */
export function createZip(files: Readonly<Record<string, string>>): Uint8Array<ArrayBuffer> {
  const local: Uint8Array[] = []
  const central: Uint8Array[] = []
  let offset = 0
  for (const [path, content] of Object.entries(files)) {
    const name = encoder.encode(path)
    const data = encoder.encode(content)
    // Campos comunes de ambas cabeceras: versión, UTF-8, sin comprimir, 1 de enero de 1980, CRC, tamaños y nombre.
    const common = new DataView(new ArrayBuffer(26))
    common.setUint16(0, 20, true)
    common.setUint16(2, 0x0800, true)
    common.setUint16(8, 0x0021, true)
    common.setUint32(10, crc32(data), true)
    common.setUint32(14, data.length, true)
    common.setUint32(18, data.length, true)
    common.setUint16(22, name.length, true)
    const fields = new Uint8Array(common.buffer)

    const directory = new DataView(new ArrayBuffer(46))
    directory.setUint32(0, CENTRAL_HEADER, true)
    directory.setUint16(4, 20, true)
    new Uint8Array(directory.buffer).set(fields, 6)
    directory.setUint32(42, offset, true)
    central.push(new Uint8Array(directory.buffer), name)

    const signature = new DataView(new ArrayBuffer(4))
    signature.setUint32(0, LOCAL_HEADER, true)
    local.push(new Uint8Array(signature.buffer), fields, name, data)
    offset += 30 + name.length + data.length
  }
  const count = Object.keys(files).length
  const end = new DataView(new ArrayBuffer(END_SIZE))
  end.setUint32(0, END_OF_DIRECTORY, true)
  end.setUint16(8, count, true)
  end.setUint16(10, count, true)
  end.setUint32(12, central.reduce((sum, part) => sum + part.length, 0), true)
  end.setUint32(16, offset, true)

  const parts = [...local, ...central, new Uint8Array(end.buffer)]
  const result = new Uint8Array(parts.reduce((sum, part) => sum + part.length, 0))
  let at = 0
  for (const part of parts) {
    result.set(part, at)
    at += part.length
  }
  return result
}
