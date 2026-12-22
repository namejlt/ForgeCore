import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
export default defineConfig({
  plugins: [vue()],
  server: { port: 5173, proxy: { '/api': 'http://localhost:8080' } },
 test: { environment: 'jsdom', globals: true, setupFiles: ['./src/test/setup.ts'] },
  build: {
    rollupOptions: {
      output: {
        manualChunks(id) {
          if (!id.includes('node_modules')) return undefined
          if (id.includes('@xyflow')) return 'vue-flow'
          if (id.includes('ant-design-vue')) return 'ant-design'
          if (id.includes('@tanstack') || id.includes('pinia') || id.includes('vue-router') || id.includes('/vue/')) return 'vue-vendor'
          return 'vendor'
        },
      },
    },
  },
})
