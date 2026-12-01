import { fileURLToPath, URL } from 'node:url'

import { defineConfig } from 'vitest/config'
import vue from '@vitejs/plugin-vue'

// Eigene Datei statt vite.config.ts: Deren Entwicklungsserver liest die lokalen
// TLS-Zertifikate, die Tests und CI nicht haben
export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) }
  },
  test: {
    environment: 'jsdom',
    setupFiles: ['./test/setup.ts'],
    // Jeder Test beginnt ohne Ersatz-Globals und mit echten Methoden statt Spies
    unstubGlobals: true,
    restoreMocks: true
  }
})
