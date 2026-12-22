import { defineConfig, type Plugin } from 'vite'
import vue from '@vitejs/plugin-vue'
import fs from 'node:fs'
import path from 'node:path'

const docsDir = path.resolve(__dirname, '../docs')
const docsImagesDir = path.resolve(docsDir, 'images')

/** 开发预览时直接映射 ../docs/images，构建时保留 ../docs/images 避免仓库重复存图 */
function sharedDocsImagesPlugin(): Plugin {
  return {
    name: 'shared-docs-images',
    configureServer(server) {
      server.middlewares.use('/version.json', (_req, res, next) => {
        const target = path.resolve(docsDir, 'version.json')
        if (!fs.existsSync(target)) return next()
        res.setHeader('Content-Type', 'application/json; charset=utf-8')
        fs.createReadStream(target).pipe(res)
      })
      server.middlewares.use('/images', (req, res, next) => {
        const clean = (req.url || '').split('?')[0].replace(/^\/+/, '')
        const target = path.resolve(docsImagesDir, clean)
        if (!target.startsWith(docsImagesDir) || !fs.existsSync(target) || !fs.statSync(target).isFile()) {
          return next()
        }
        const ext = path.extname(target).toLowerCase()
        const mime = ext === '.png' ? 'image/png' : ext === '.jpg' || ext === '.jpeg' ? 'image/jpeg' : ext === '.svg' ? 'image/svg+xml' : 'application/octet-stream'
        res.setHeader('Content-Type', mime)
        fs.createReadStream(target).pipe(res)
      })
    },
    buildStart() {
      // 清理上次构建的旧 assets，保留 ../docs/images 与 .nojekyll 等文件
      const assetsDir = path.resolve(docsDir, 'assets')
      if (fs.existsSync(assetsDir)) {
        fs.rmSync(assetsDir, { recursive: true, force: true })
      }
      for (const legacy of ['app.js', 'styles.css']) {
        const p = path.resolve(docsDir, legacy)
        if (fs.existsSync(p)) fs.rmSync(p, { force: true })
      }
    },
  }
}

export default defineConfig({
  base: './',
  publicDir: false,
  plugins: [vue({ template: { transformAssetUrls: false } }), sharedDocsImagesPlugin()],
  build: {
    outDir: '../docs',
    emptyOutDir: false,
    assetsDir: 'assets',
    sourcemap: false,
    target: 'es2020',
  },
})
