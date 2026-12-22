'use strict';
const fs = require('node:fs');
const path = require('node:path');
const entry = path.resolve(process.argv[2]);
const port = Number(process.argv[3]);
if (!Number.isInteger(port) || port < 1024 || port > 65535) throw new Error('Invalid runtime port');
process.env.CATVOD_DISABLE_AUTOSTART = '1';
if (process.argv[4] === '--host-comments') {
  process.env.SKIP_DANMU_API_BOOT = '1';
  process.argv.splice(4, 1);
}
process.env.HOST = '127.0.0.1';
process.env.PORT = String(port);
process.env.DEV_HTTP_PORT = String(port);
process.env.NODE_PATH = process.cwd();
process.env.CATPAW_CUSTOM_SPIDER_DIR = path.join(process.cwd(), 'custom-spiders');
fs.mkdirSync(process.env.CATPAW_CUSTOM_SPIDER_DIR, { recursive: true });
globalThis.catServerFactory = handler => {
  const server = require('node:http').createServer(handler);
  const listen = server.listen.bind(server);
  server.listen = function (...args) {
    if (args[0] && typeof args[0] === 'object') {
      return listen({ ...args[0], port, host: '127.0.0.1' }, ...args.slice(1));
    }
    const callback = args.find(value => typeof value === 'function');
    return callback ? listen(port, '127.0.0.1', callback) : listen(port, '127.0.0.1');
  };
  return server;
};
globalThis.catDartServerPort = () => 0;
const logPath = path.join(process.cwd(), 'runtime.log');
fs.writeFileSync(logPath, '');
const log = (...values) => {
  if (fs.statSync(logPath).size < 2 * 1024 * 1024) {
    fs.appendFileSync(logPath, values.map(value => value instanceof Error ? value.stack :
      typeof value === 'object' ? require('node:util').inspect(value, { depth: 2, maxArrayLength: 10 }) : String(value)).join(' ') + '\n');
  }
};
console.log = log;
console.error = log;
console.warn = log;
async function start() {
  const configPath = path.join(path.dirname(entry), 'index.config.js');
  const hasConfig = path.basename(entry) === 'index.js' && fs.existsSync(configPath);
  const settings = hasConfig ? require(configPath) : undefined;
  const runtime = require(entry);
  if (typeof runtime.start !== 'function') throw new Error('Cat source must export start()');
  return hasConfig ? runtime.start(settings?.default ?? settings) : runtime.start();
}
start().catch(error => { log(error); process.exit(1); });
