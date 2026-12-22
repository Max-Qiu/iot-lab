import { defineConfig, loadEnv } from 'vite'
import vue from '@vitejs/plugin-vue'
import { fileURLToPath } from 'node:url'
import AutoImport from 'unplugin-auto-import/vite'
import Components from 'unplugin-vue-components/vite'
import { ElementPlusResolver } from 'unplugin-vue-components/resolvers'

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, fileURLToPath(new URL('.', import.meta.url)))
  const target = env.VITE_API_TARGET || 'http://127.0.0.1:8080'
  // main.ts 已统一加载主题，组件解析器无需再逐项引入 CSS。
  const resolvers = [ElementPlusResolver({ importStyle: false })]

  return {
    plugins: [
      vue(),
      AutoImport({
        resolvers,
        imports: ['vue', 'vue-router', 'pinia'],
        dts: 'src/auto-imports.d.ts',
      }),
      Components({
        resolvers,
        dts: 'src/components.d.ts',
      }),
    ],
    resolve: {
      alias: {
        '@': fileURLToPath(new URL('./src', import.meta.url)),
      },
    },
    build: {
      rollupOptions: {
        output: {
          manualChunks(id) {
            if (!id.includes('node_modules')) return
            if (id.includes('echarts')) return 'vendor-echarts'
            if (id.includes('element-plus') || id.includes('@element-plus')) return 'vendor-element'
            if (id.includes('vue') || id.includes('pinia')) return 'vendor-vue'
          },
        },
      },
    },
    server: {
      host: '127.0.0.1',
      port: 35172,
      strictPort: true,
      proxy: {
        // 服务端路由已包含 /api，转发时保留完整路径。
        '/api': { target, changeOrigin: true },
        '/ws': { target, changeOrigin: true, ws: true },
      },
    },
    preview: { host: '127.0.0.1' },
  }
})
