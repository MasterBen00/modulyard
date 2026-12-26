// Draws the icons for phones and computers from public/logo.svg. Run "node make-icons.mjs" in this folder after changing the logo.
import { readFileSync } from 'node:fs'
import { chromium } from '@playwright/test'

const logo = readFileSync('public/logo.svg', 'utf8')
const browser = await chromium.launch()
const page = await browser.newPage()
for (const [name, size, square] of [['icon-192', 192, false], ['icon-512', 512, false], ['icon-full', 512, true], ['icon-apple', 180, true]]) {
  await page.setViewportSize({ width: size, height: size })
  // Phones cut their own corners, so they get a full square.
  await page.setContent(`<style>body{margin:0}svg{display:block;width:100vw;height:100vh}</style>${square ? logo.replace(/ rx="[\d.]+"/, '') : logo}`)
  await page.screenshot({ path: `public/${name}.png`, omitBackground: true })
}
await browser.close()
