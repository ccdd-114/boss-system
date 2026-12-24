import { fileURLToPath, URL } from 'node:url'
import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

const proxy = {
  '/boss/admin-api': {
    target: process.env.BOSS_PROXY_TARGET || 'http://127.0.0.1:8093',
    changeOrigin: true,
  },
}

export default defineConfig({
  base: '/boss/',
  plugins: [vue()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  server: {
    port: 5176,
    open: false,
    proxy,
  },
  preview: {
    port: 5176,
    proxy,
  },
})
