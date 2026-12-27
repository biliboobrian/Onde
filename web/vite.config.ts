import { defineConfig } from 'vite'
import { svelte } from '@sveltejs/vite-plugin-svelte'

// En développement, l'API est celle du serveur lancé à côté (PORT=8123).
export default defineConfig({
  plugins: [svelte()],
  server: { proxy: { '/api': 'http://localhost:8123' } },
  build: { target: 'es2022' },
})
