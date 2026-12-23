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
      rolldownOptions: {
        output: {
          codeSplitting: {
            groups: [
              { name: 'vendor-zrender', test: /node_modules.*zrender/, priority: 4 },
              { name: 'vendor-echarts', test: /node_modules.*echarts/, priority: 3 },
              {
                name: 'vendor-element',
                test: /node_modules.*element-plus/,
                priority: 2,
                includeDependenciesRecursively: false,
              },
              { name: 'vendor-vue', test: /node_modules.*(vue|pinia)/, priority: 1 },
            ],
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
        // 保留浏览器的 Host 和 Origin，交给后端执行同源校验。
        '/ws': { target, ws: true },
      },
    },
    preview: { host: '127.0.0.1' },
  }
})
