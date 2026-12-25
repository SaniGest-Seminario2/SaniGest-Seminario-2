/** Guarda un archivo en el equipo con ese nombre, sin abrirlo en el navegador. */
export function downloadFile(filename: string, content: Blob): void {
  const url = URL.createObjectURL(content)
  const link = document.createElement('a')
  link.href = url
  link.download = filename
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}
