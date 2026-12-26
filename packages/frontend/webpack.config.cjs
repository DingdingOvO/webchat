const path = require('path');
const HtmlWebpackPlugin = require('html-webpack-plugin');
const CopyWebpackPlugin = require('copy-webpack-plugin');

module.exports = (env, argv) => {
  const isDev = argv.mode === 'development';

  return {
    entry: './src/index.tsx',
    output: {
      path: path.resolve(__dirname, 'dist'),
      filename: 'bundle.[contenthash:8].js',
      clean: true,
    },
    resolve: {
      extensions: ['.ts', '.tsx', '.js', '.jsx', '.md'],
      alias: {
        '@docs': path.resolve(__dirname, '../../docs'),
      },
    },
    module: {
      rules: [
        {
          test: /\.tsx?$/,
          use: 'ts-loader',
          exclude: /node_modules/,
        },
        {
          test: /\.css$/,
          oneOf: [
            {
              test: /\.module\.css$/,
              use: [
                'style-loader',
                {
                  loader: 'css-loader',
                  options: {
                    modules: {
                      namedExport: false,
                      // 生产也保留「文件名+语义名」前缀：纯哈希类名让 E2E 的
                      // [class*=layout] 匹配全部失效，线上排查也无法凭 DOM 定位样式。
                      localIdentName: '[name]__[local]--[hash:base64:5]',
                    },
                  },
                },
              ],
            },
            {
              use: ['style-loader', 'css-loader'],
            },
          ],
        },
        {
          test: /\.md$/,
          type: 'asset/source',
        },
      ],
    },
    plugins: [
      new HtmlWebpackPlugin({
        template: './public/index.html',
      }),
      // config.js 需在产物里可被运行时替换（打包时填 serverUrl），原样复制不做处理。
      new CopyWebpackPlugin({
        patterns: [
          { from: 'public/config.js', to: 'config.js' },
          // PWA 资产：manifest + 图标 + service worker 原样进产物
          { from: 'public/manifest.json', to: 'manifest.json' },
          { from: 'public/sw.js', to: 'sw.js' },
          { from: 'public/icons', to: 'icons' },
          /* GitHub Pages SPA：未知路径回退 404.html（gh-pages 官方 SPA 方案）。
             本地静态服务器同样可用（有 404 页兜底的托管均适用）。 */
          { from: 'public/index.html', to: '404.html' },
          /* Cloudflare Pages SPA 兜底函数（404 时回 index，history 路由） */
          { from: 'public/functions', to: 'functions' },
        ],
      }),
    ],
    devServer: {
      port: 3000,
      hot: true,
      open: false,
      historyApiFallback: true,
      allowedHosts: 'all',
      proxy: [
        {
          context: ['/api', '/ws/chat'],
          // 后端端口可配（BACKEND_PORT）：本地默认 8080；并行/避让场景（如 8090）不必改代码
          target: `http://localhost:${process.env.BACKEND_PORT || 8080}`,
          ws: true,
        },
      ],
    },
    devtool: isDev ? 'eval-source-map' : 'source-map',
  };
};
