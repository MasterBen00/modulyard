/** Works out a whole look from one colour. Also used by the generator, so this file needs nothing else. */

export interface Look { color: string; corners: number; flat: boolean; grey: 'plain' | 'tinted' }
export type Variables = Record<string, string>

type Three = [number, number, number]
const straight = (v: number) => (v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4)
const curved = (v: number) => (v <= 0.0031308 ? v * 12.92 : 1.055 * v ** (1 / 2.4) - 0.055)
const parts = (hex: string) => [1, 3, 5].map((i) => straight(Number.parseInt(hex.slice(i, i + 2), 16) / 255)) as Three
const inside = (rgb: Three) => rgb.every((v) => v >= -0.0005 && v <= 1.0005)

/** Lightness, strength and hue, the way people see them (OKLCH). */
export function seen(hex: string): Three {
  const [r, g, b] = parts(hex)
  const l = Math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
  const m = Math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
  const s = Math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
  const x = 1.9779984951 * l - 2.428592205 * m + 0.4505937099 * s
  const y = 0.0259040371 * l + 0.7827717662 * m - 0.808675766 * s
  return [0.2104542553 * l + 0.793617785 * m - 0.0040720468 * s, Math.hypot(x, y), Math.atan2(y, x)]
}

function screen([light, strength, hue]: Three): Three {
  const x = strength * Math.cos(hue)
  const y = strength * Math.sin(hue)
  const l = (light + 0.3963377774 * x + 0.2158037573 * y) ** 3
  const m = (light - 0.1055613458 * x - 0.0638541728 * y) ** 3
  const s = (light - 0.0894841775 * x - 1.291485548 * y) ** 3
  return [4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s, -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s, -0.0041960863 * l - 0.7034186147 * m + 1.707614701 * s]
}

/** Screens cannot show every colour. It then gets paler, but keeps its hue. */
export function hexOf([light, strength, hue]: Three): string {
  let c = strength
  while (c > 0 && !inside(screen([light, c, hue]))) c = Math.max(0, c - 0.004)
  return `#${screen([light, c, hue]).map((v) => Math.round(curved(Math.min(1, Math.max(0, v))) * 255).toString(16).padStart(2, '0')).join('')}`
}

/** From 1 to 21. Text needs 4.5 to be easy to read (WCAG 2.2, AA). */
export function contrast(a: string, b: string): number {
  const [x, y] = [a, b].map((hex) => { const [r, g, l] = parts(hex); return 0.2126 * r + 0.7152 * g + 0.0722 * l }) as [number, number]
  return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05)
}

/** The lightest colour of this hue, from a start on, that can be read on the other one. */
function readable(light: number, strength: number, hue: number, on: string, darker: boolean): number {
  let l = light
  while (l > 0.05 && l < 0.98 && contrast(hexOf([l, strength, hue]), on) < 4.6) l += darker ? -0.005 : 0.005
  return l
}

const PANEL = { light: '#ffffff', dark: '#151518' }

export function variables(look: Look): { all: Variables; dark: Variables } {
  const [light, strength, hue] = seen(look.color)
  // The chosen colour itself where white text can be read on it, and a darker one where it cannot.
  const main = readable(Math.min(light, 0.62), strength, hue, PANEL.light, true)
  const bright = readable(Math.max(0.7, main), strength * 0.85, hue, PANEL.dark, false)
  const shades: [number, number, number][] = [
    [50, 0.972, 0.1], [100, 0.94, 0.22], [200, 0.89, 0.4], [300, 0.82, 0.65], [400, bright, 0.85], [500, (bright + main) / 2, 1], [600, main, 1],
    [700, main * 0.88, 0.95], [800, main * 0.76, 0.8], [900, main * 0.67, 0.68], [950, main * 0.48, 0.5],
  ]
  const all: Variables = Object.fromEntries(shades.map(([name, l, c]) => [`--color-yard-${name}`, hexOf([l, strength * c, hue])]))
  const top = all['--color-yard-600']!
  const low = hexOf([main * 0.92, strength, hue])
  // Greys that lean a little towards the colour of the brand.
  const lean = look.grey === 'tinted' && strength > 0.02 ? 1 : 0
  return {
    all: {
      ...all, '--ui-radius': `${look.corners}rem`,
      '--button-from': top, '--button-to': look.flat ? top : low, '--button-over': all['--color-yard-700']!, '--button-edge': look.flat ? top : all['--color-yard-700']!,
      '--page': lean ? hexOf([0.985, 0.006, hue]) : '#fbfbfb', '--panel': PANEL.light,
    },
    dark: { '--page': lean ? hexOf([0.15, 0.012, hue]) : '#0c0c0e', '--panel': lean ? hexOf([0.19, 0.014, hue]) : PANEL.dark },
  }
}

const lines = (all: Variables, keep: (name: string) => boolean) => Object.entries(all).filter(([name]) => keep(name)).map(([name, value]) => `  ${name}: ${value};\n`).join('')

/** The file core/look.css. */
export function file(look: Look): string {
  const { all, dark } = variables(look)
  const color = (name: string) => name.startsWith('--color-')
  return `/* The look of this app, made from ${look.color}. Make another one under Developer, Theme builder, and put it here. */\n@theme static {\n${lines(all, color)}}\n\n:root {\n${lines(all, (n) => !color(n))}}\n.dark {\n${lines(dark, () => true)}}\n`
}
