import { fileURLToPath } from 'node:url';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

export default defineConfig({
  plugins: [react()],
  resolve: {
    alias: {
      // 与 webpack.config.cjs 保持一致：文档页 import 的 markdown / config 走仓库 docs 目录
      '@docs': fileURLToPath(new URL('../../docs', import.meta.url)),
    },
  },
  test: {
    // 统一用 jsdom：纯函数测试也能跑，涉及 window/localStorage 的测试（配置、响应式、Context）
    // 无需逐文件加环境注释。dom 环境更贴近真实浏览器行为。
    environment: 'jsdom',
    include: ['src/**/*.test.ts', 'src/**/*.test.tsx'],
    clearMocks: true,
    restoreMocks: true,
  },
});
