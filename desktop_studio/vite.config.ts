import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

export default defineConfig({
  plugins: [react()],
  clearScreen: false,
  worker: { format: 'es' },
  server: {
    port: 5178,
    strictPort: true
  }
})
