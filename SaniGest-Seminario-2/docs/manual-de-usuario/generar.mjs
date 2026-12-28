// Genera ../manual-de-usuario.pdf a partir de manual.md.
// Uso: npm i --no-save puppeteer-core marked pdfjs-dist && node generar.mjs   (CHROME=<ruta> si no está en la habitual)
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { marked } from 'marked'
import { getDocument } from 'pdfjs-dist/legacy/build/pdf.mjs'
import puppeteer from 'puppeteer-core'

const dir = path.dirname(fileURLToPath(import.meta.url))
const chrome = process.env.CHROME ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe'
const headings = []
const body = marked.parse(fs.readFileSync(path.join(dir, 'manual.md'), 'utf8'))
  .replace(/<h([12])>(.*?)<\/h\1>/g, (_, level, text) => {
    const id = `s${headings.length}`
    headings.push({ id, level: Number(level), text })
    return `<h${level} id="${id}">${text}</h${level}>`
  })
  .replace(/<p><img src="img\/(.*?)" alt="(.*?)"><\/p>/g, (_, src, alt) =>
    `<figure class="${src.startsWith('d-') ? 'dialog' : ''}"><img src="${pathToFileURL(path.join(dir, 'img', src))}"><figcaption>${alt}</figcaption></figure>`)

const css = `
@page{size:A4;margin:18mm 17mm 18mm}
*{box-sizing:border-box}
body{font:10.3pt/1.5 "Segoe UI",Arial,sans-serif;color:#1c2b3a;margin:0}
.cover{height:255mm;display:flex;flex-direction:column;justify-content:center;break-after:page}
.cover b{font-size:15pt;color:#2a75b3}.cover .t{font-size:36pt;font-weight:700;line-height:1.15;margin:4mm 0;color:#143653}
.cover p{font-size:13pt;color:#4a5b6b;max-width:135mm;margin:0 0 3mm}
.toc{break-after:page}.toc .h{font-size:20pt;font-weight:700;color:#143653;margin-bottom:4mm}
.toc ol{list-style:none;margin:0;padding:0;columns:2;column-gap:10mm}
.toc a{display:flex;gap:2mm;color:inherit;text-decoration:none;font-size:9.2pt;line-height:1.55}
.toc a i{flex:1;border-bottom:1px dotted #b6c2cd;margin-bottom:1.2mm}
.toc .l1{font-weight:700;margin-top:1.6mm;color:#143653;break-after:avoid}.toc .l2 a{padding-left:3mm}
h1{font-size:20pt;color:#143653;border-bottom:2px solid #143653;padding-bottom:2mm;margin:0 0 5mm;break-before:page}
h2{font-size:13.5pt;color:#1f5f96;margin:7mm 0 2mm;break-after:avoid}
h1+h2{margin-top:0}
p,ul,ol{margin:0 0 3mm}li{margin-bottom:1mm;break-inside:avoid}ul,ol{padding-left:6mm}
table{border-collapse:collapse;width:100%;margin:2mm 0 4mm;font-size:9.1pt;line-height:1.4}
th{background:#143653;color:#fff;text-align:left}th,td{border:1px solid #cfd9e2;padding:1.4mm 2mm;vertical-align:top}
tr{break-inside:avoid}thead{display:table-header-group}tbody tr:nth-child(even){background:#f5f8fb}
code{font-family:Consolas,monospace;font-size:.95em;background:#eef3f8;padding:0 1mm;border-radius:2px;overflow-wrap:anywhere}
blockquote{margin:3mm 0 4mm;padding:2.5mm 4mm;background:#fff7e3;border-left:3px solid #e0a100;break-inside:avoid}
blockquote p:last-child{margin:0}
figure{margin:3mm 0 5mm;text-align:center;break-inside:avoid}
figure img{max-width:100%;max-height:150mm;border:1px solid #cfd9e2;border-radius:3px}
figure.dialog img{max-width:105mm;max-height:105mm}
figcaption{font-size:8.5pt;color:#5d6d7c;margin-top:1mm}`

const page = (pages) => `<!doctype html><html lang="es"><head><meta charset="utf-8"><title>Manual de usuario de SaniGest</title><style>${css}</style></head><body>
<div class="cover"><b>SaniGest</b><div class="t">Manual de usuario</div><p>Cómo usar el sistema desde cero: qué configurar, en qué orden y para qué sirve cada cosa.</p><p>Diciembre de 2026</p></div>
<div class="toc"><div class="h">Contenido</div><ol>${headings.map((h, i) => `<li class="l${h.level}"><a href="#${h.id}"><span>${h.text}</span><i></i><span>${pages[i] ?? '00'}</span></a></li>`).join('')}</ol></div>${body}</body></html>`

const browser = await puppeteer.launch({ executablePath: chrome, headless: true, args: ['--allow-file-access-from-files'] })
const tab = await browser.newPage()
const temp = path.join(dir, '.manual.html')
async function print(pages) {
  fs.writeFileSync(temp, page(pages))
  await tab.goto(pathToFileURL(temp).href, { waitUntil: 'load' })
  return tab.pdf({
    preferCSSPageSize: true, printBackground: true, outline: true, tagged: true, displayHeaderFooter: true, headerTemplate: '<span></span>',
    footerTemplate: '<div style="width:100%;font:8px Segoe UI;color:#5d6d7c;padding:0 17mm;display:flex;justify-content:space-between"><span>SaniGest · Manual de usuario</span><span class="pageNumber"></span></div>',
  })
}
/** Página de cada título, según los marcadores del propio PDF. */
async function locate(pdf) {
  const doc = await getDocument({ data: new Uint8Array(pdf) }).promise
  const flat = (items) => items.flatMap((item) => [item, ...flat(item.items)])
  const marks = flat(await doc.getOutline())
  // El texto de cada título, sin etiquetas ni entidades, tal como lo muestra la página que se acaba de imprimir.
  const titles = await tab.$$eval('h1, h2', (elements) => elements.map((element) => element.textContent.trim()))
  if (marks.length !== headings.length) throw new Error(`Marcadores: ${marks.length}; títulos: ${headings.length}`)
  return Promise.all(marks.map(async (mark, i) => {
    if (mark.title.trim() !== titles[i]) throw new Error(`No coincide: ${mark.title}`)
    const dest = typeof mark.dest === 'string' ? await doc.getDestination(mark.dest) : mark.dest
    return (await doc.getPageIndex(dest[0])) + 1
  }))
}
try {
  const pages = await locate(await print([]))
  const pdf = await print(pages)
  if (String(await locate(pdf)) !== String(pages)) throw new Error('El índice movió las páginas')
  fs.writeFileSync(path.join(dir, '..', 'manual-de-usuario.pdf'), pdf)
  console.log('Listo:', headings.length, 'títulos,', (pdf.length / 1e6).toFixed(1), 'MB')
} finally {
  fs.unlinkSync(temp)
  await browser.close()
}
