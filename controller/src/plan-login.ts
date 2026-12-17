import { spawn } from 'node:child_process';
import { createHash, randomBytes } from 'node:crypto';
import { once } from 'node:events';
import { createServer } from 'node:http';
import { childEnvironment } from './launcher.js';
import { client, token, type Account } from './plan-storage.js';

export const resource = 'https://api.openai.com/v1';
export const issuer = 'https://auth.openai.com';
const random = () => randomBytes(32).toString('base64url');

function openBrowser(localUrl: string) {
  // Only the one-use loopback URL goes into argv. The bearer, code and ID token never do.
  const windows = process.platform === 'win32';
  const command = windows ? 'rundll32.exe' : process.platform === 'darwin' ? '/usr/bin/open' : 'xdg-open';
  const args = windows ? ['url.dll,FileProtocolHandler', localUrl] : [localUrl];
  const env = childEnvironment(process.env);
  if (process.platform === 'linux') {
    for (const key of ['DISPLAY', 'WAYLAND_DISPLAY', 'XDG_RUNTIME_DIR', 'DBUS_SESSION_BUS_ADDRESS', 'XAUTHORITY']) {
      if (process.env[key]) env[key] = process.env[key];
    }
  }
  const child = spawn(command, args, { env, shell: false, stdio: 'ignore', windowsHide: true });
  return new Promise<void>((resolve, reject) => {
    child.once('error', reject);
    child.once('exit', code => code === 0 ? resolve() : reject(new Error('Browser unavailable')));
  });
}

type Grant = { clientId: string; code: string; nonce: string; redirect: string; verifier: string };
export async function grant(host: string, previous?: Account, browser = openBrowser): Promise<Grant> {
  const state = random(), nonce = random(), verifier = random(), start = '/begin/' + random();
  const challenge = createHash('sha256').update(verifier).digest('base64url');
  const listener = createServer({ maxHeaderSize: 16_384, headersTimeout: 5_000, requestTimeout: 5000 });
  listener.maxConnections = 8;
  listener.setTimeout(5000, socket => socket.destroy());
  try {
    listener.listen(0, '127.0.0.1');
    await once(listener, 'listening');
    const address = listener.address();
    if (!address || typeof address === 'string') throw new Error('Loopback listener unavailable');
    const hostname = '127.0.0.1:' + address.port;
    const base = 'http://' + hostname;
    const redirect = base + '/auth/callback';
    const url = new URL('/api/accounts/authorize', issuer);
    url.search = new URLSearchParams({
      client_id: previous?.clientId ?? 'dynamic_agent_client', ext_agent_host_id: host,
      ...(previous ? {} : { agent_name_hint: 'Olympus' }),
      ...(previous?.credentials ? { id_token_hint: previous.credentials.id } : {}),
      response_type: 'code', redirect_uri: redirect, resource, state, nonce,
      code_challenge: challenge, code_challenge_method: 'S256',
      scope: 'openid profile email offline_access resource.invoke chatgpt.tokens.use.direct',
    }).toString();
    const result = Promise.withResolvers<Grant>();
    const timeout = setTimeout(() => result.reject(new Error('Sign-in timed out')), 180_000);
    let started = false;
    listener.on('request', (req, res) => {
      res.setHeader('cache-control', 'no-store');
      res.setHeader('content-type', 'text/plain; charset=utf-8');
      res.setHeader('referrer-policy', 'no-referrer');
      res.setHeader('content-security-policy', "default-src 'none'; frame-ancestors 'none'");
      res.setHeader('connection', 'close');
      if (req.method !== 'GET' || req.headers.host !== hostname) return res.writeHead(400).end();
      if (!started && req.url === start) {
        started = true;
        return res.writeHead(302, { location: url.href }).end();
      }
      if (!started || !req.url?.startsWith('/auth/callback?')) return res.writeHead(404).end();
      const query = new URLSearchParams(req.url.slice('/auth/callback?'.length));
      if (query.getAll('state').length !== 1 || query.get('state') !== state) return res.writeHead(400).end();
      started = false;
      const id = client.safeParse(query.get('client_id') ?? previous?.clientId);
      const code = token.safeParse(query.get('code'));
      if (query.has('error') || query.getAll('client_id').length > 1 || query.getAll('code').length !== 1
          || !code.success || !id.success || previous && id.data !== previous.clientId) {
        res.writeHead(400).end('Sign-in cancelled or invalid. Return to Olympus.');
        result.reject(new Error('Invalid sign-in'));
      } else {
        res.end('Return to Olympus to check whether sign-in succeeded. You can close this tab.');
        result.resolve({ clientId: id.data, code: code.data, verifier, nonce, redirect });
      }
      return;
    });
    try {
      void browser(base + start).catch(result.reject);
      return await result.promise;
    } finally { clearTimeout(timeout); }
  } finally {
    listener.close();
    listener.closeAllConnections();
  }
}
