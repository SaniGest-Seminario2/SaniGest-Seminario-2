import { translator } from '@/shared/i18n'

const t = translator('imports')

/**
 * The minimum of ZIP to read and write an `.xlsx` without dependencies: it decompresses with the browser's
 * `DecompressionStream` and writes uncompressed (the templates take up a few KB).
 */

/** A file that is not a readable `.xlsx`. `message` is fit to be shown. */
export class XlsxError extends Error {}

export const NOT_XLSX = t('notXlsx')
export const TOO_BIG = t('tooMuchContent')

/** Per decompressed part: a small ZIP can take up gigabytes when opened. */
const MAX_INFLATED_BYTES = 30 * 1024 * 1024
const LOCAL_HEADER = 0x04034b50
const CENTRAL_HEADER = 0x02014b50
const END_OF_DIRECTORY = 0x06054b50
const END_SIZE = 22

const decoder = new TextDecoder()
const encoder = new TextEncoder()

type ZipEntry = { method: number; compressedSize: number; offset: number }

/** Reads the text of a part of the ZIP; `null` if it does not exist. */
export type ZipReader = (name: string) => Promise<string | null>

export function openZip(buffer: ArrayBuffer): ZipReader {
  const view = new DataView(buffer)
  let entries: Map<string, ZipEntry>
  try {
    entries = readDirectory(view)
  } catch (error) {
    // An offset outside the file: it is truncated or is not a ZIP.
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
      if (entry.method === 8) return decoder.decode(await inflateData(data))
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

async function inflateData(data: Uint8Array<ArrayBuffer>): Promise<Uint8Array> {
  const stream = new DecompressionStream('deflate-raw')
  const writer = stream.writable.getWriter()
  // Corrupt data also rejects the read, which is where it is handled.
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

const CRC_TABLE = Uint32Array.from({ length: 256 }, (_, count) => {
  let checksum = count
  for (let k = 0; k < 8; k++) checksum = checksum & 1 ? 0xedb88320 ^ (checksum >>> 1) : checksum >>> 1
  return checksum
})

function crc32(data: Uint8Array): number {
  let crc = 0xffffffff
  for (const byte of data) crc = CRC_TABLE[(crc ^ byte) & 0xff] ^ (crc >>> 8)
  return (crc ^ 0xffffffff) >>> 0
}

/** Names (ASCII) and content → the ZIP file. */
export function createZip(files: Readonly<Record<string, string>>): Uint8Array<ArrayBuffer> {
  const local: Uint8Array[] = []
  const central: Uint8Array[] = []
  let offset = 0
  for (const [path, content] of Object.entries(files)) {
    const name = encoder.encode(path)
    const data = encoder.encode(content)
    // Fields common to both headers: version, UTF-8, uncompressed, January 1, 1980, CRC, sizes and name.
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
