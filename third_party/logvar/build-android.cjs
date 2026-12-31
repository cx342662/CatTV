// Build from the pinned runtime inputs documented in README.md.
const esbuild = require('esbuild');
const path = require('node:path');
const fs = require('node:fs');

if (esbuild.version !== '0.25.10' || process.argv.length !== 4) {
  throw new Error('Use esbuild 0.25.10 and node build-android.cjs <source> <output>');
}
esbuild.build({
  absWorkingDir: path.resolve(process.argv[2]),
  entryPoints: ['danmu_api/worker.js'],
  outdir: path.resolve(process.argv[3]),
  splitting: true,
  outExtension: { '.js': '.mjs' },
  bundle: true,
  platform: 'node',
  format: 'esm',
  target: 'node24',
  minifyWhitespace: true,
  banner: { js: 'import {createRequire as __lvRequire} from "node:module";const require=__lvRequire(import.meta.url);' },
  // No Redis backend is configured. Node 24 supplies Web Streams.
  external: ['redis', 'web-streams-polyfill/*'],
  plugins: [{
    name: 'local-android',
    setup(build) {
      // Upstream hides the Node imports from its web builds. Resolve them here.
      build.onLoad({ filter: /[\\/](handler-factory|http-util)\.js$/ }, ({ path: file }) => ({
        contents: fs.readFileSync(file, 'utf8')
          .replaceAll("import(['./node-handler', '.js'].join(''))", "import('./node-handler.js')")
          .replaceAll('import(undiciName)', "import('undici')")
      }));
    }
  }]
}).catch(() => { process.exitCode = 1; });
