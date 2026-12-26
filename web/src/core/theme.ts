export type Theme = 'system' | 'light' | 'dark'

const device = matchMedia('(prefers-color-scheme: dark)')

export function currentTheme(): Theme {
  const saved = localStorage.getItem('theme')
  return saved === 'light' || saved === 'dark' ? saved : 'system'
}

export function applyTheme(theme = currentTheme()) {
  if (theme === 'system') localStorage.removeItem('theme')
  else localStorage.setItem('theme', theme)
  document.documentElement.classList.toggle('dark', theme === 'dark' || (theme === 'system' && device.matches))
}

device.addEventListener('change', () => applyTheme())
