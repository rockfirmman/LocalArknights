// LocalArknights 客户端请求改写代理
// 模拟器/设备通过 hosts 把官方域名指到本机后，HTTPS(443) 在这里终止，
// 源码原样（保留原始 Host 头）转发到本机运行的 LocalArknights 服务端 HTTP 10029 端口。
const https = require('https');
const tls = require('tls');
const http = require('http');
const fs = require('fs');
const path = require('path');

const LISTEN_PORT = 443;
const UPSTREAM_HOST = '127.0.0.1';
const UPSTREAM_PORT = 10029;
const certDir = path.join(__dirname, 'certs');
const logFile = path.join(__dirname, 'proxy.log');

function log(line) {
  const s = new Date().toISOString() + ' ' + line + '\n';
  fs.appendFile(logFile, s, () => {});
  process.stdout.write(s);
}

const secureCtx = tls.createSecureContext({
  key: fs.readFileSync(path.join(certDir, 'server.key')),
  cert: fs.readFileSync(path.join(certDir, 'server.pem')),
});
const server = https.createServer({
  key: fs.readFileSync(path.join(certDir, 'server.key')),
  cert: fs.readFileSync(path.join(certDir, 'server.pem')),
  SNICallback: (servername, cb) => {
    log('SNI ' + servername);
    cb(null, secureCtx);
  },
}, (req, res) => {
  const origHost = req.headers.host || '';
  // 保留原始 Host 头：服务端靠 Host 是否包含 global 区分国服/国际服
  const headers = Object.assign({}, req.headers, { host: origHost });
  const opts = {
    host: UPSTREAM_HOST,
    port: UPSTREAM_PORT,
    method: req.method,
    path: req.url,
    headers,
  };
  const preq = http.request(opts, (pres) => {
    const wrapApi = (origHost === 'as.hypergryph.com' && req.url.startsWith('/user/'));
    if (!wrapApi) {
      res.writeHead(pres.statusCode, pres.headers);
      pres.pipe(res);
      log(`${req.method} https://${origHost}${req.url} -> ${pres.statusCode}`);
      return;
    }
    const chunks = [];
    pres.on('data', (c) => chunks.push(c));
    pres.on('end', () => {
      let buf = Buffer.concat(chunks);
      try {
        const o = JSON.parse(buf.toString('utf8'));
        if (o && o.result !== undefined && o.status === undefined) {
          const inner = Object.assign({}, o);
          if (o.data && typeof o.data === 'object') Object.assign(inner, o.data);
          delete inner.result;
          const wrapped = { status: o.result === 0 ? 0 : o.result, msg: o.errMsg || o.error || 'OK', data: inner };
          buf = Buffer.from(JSON.stringify(wrapped), 'utf8');
          log('WRAP ' + req.url + ' -> ' + buf.toString().slice(0, 160));
        }
      } catch (e) {
        log('WRAPERR ' + e.message);
      }
      const h = Object.assign({}, pres.headers);
      h['content-length'] = String(buf.length);
      delete h['transfer-encoding'];
      res.writeHead(pres.statusCode, h);
      res.end(buf);
      log(`${req.method} https://${origHost}${req.url} -> ${pres.statusCode}`);
    });
  });
  preq.on('error', (e) => {
    log(`ERR ${req.method} ${origHost}${req.url} ${e.message}`);
    if (!res.headersSent) res.writeHead(502);
    res.end('bad gateway');
  });
  req.pipe(preq);
});

server.on('tlsClientError', (e) => log('TLS error: ' + e.message));

server.listen(LISTEN_PORT, '0.0.0.0', () => {
  log(`listening on 0.0.0.0:${LISTEN_PORT} -> http://${UPSTREAM_HOST}:${UPSTREAM_PORT}`);
});
