import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

const target = process.env.MINDLOOP_BACKEND || 'http://127.0.0.1:8080'
export default defineConfig({
  plugins: [vue()],
  server: { proxy: { '/api': target, '/static/images': target } },
  preview: { proxy: { '/api': target, '/static/images': target } },
})
