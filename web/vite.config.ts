import ui from '@nuxt/ui/vite'
import vue from '@vitejs/plugin-vue'
import { defineConfig } from 'vitest/config'

export default defineConfig({
  plugins: [
    vue(),
    ui({
      ui: {
        colors: { primary: 'yard', neutral: 'neutral' },
        button: {
          slots: { base: 'rounded-lg' },
          compoundVariants: [
            { color: 'primary', variant: 'solid', class: 'main-button' },
            { color: 'neutral', variant: 'outline', class: 'quiet-button ring-0' },
          ],
        },
      },
      theme: { colors: ['primary', 'neutral', 'success', 'warning', 'error'] },
      colorMode: false,
      autoImport: false,
      // Icons are packed into the app, so nothing is asked from another website.
      icon: { clientBundle: { scan: { globInclude: ['src/**/*.{vue,ts}'] } } },
    }),
  ],
  server: {
    host: '127.0.0.1',
    port: 5173,
    proxy: { '/api': `http://127.0.0.1:${process.env.BACKEND_PORT ?? 8080}`, '/s/': `http://127.0.0.1:${process.env.BACKEND_PORT ?? 8080}`, '/mcp': `http://127.0.0.1:${process.env.BACKEND_PORT ?? 8080}`, '/.well-known/': `http://127.0.0.1:${process.env.BACKEND_PORT ?? 8080}` },
  },
  test: { environment: 'jsdom', include: ['src/**/*.test.ts'] },
})
