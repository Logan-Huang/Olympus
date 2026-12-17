import { createPublicKey, verify } from 'node:crypto';
import { setTimeout as delay } from 'node:timers/promises';
import { z } from 'zod';
import { grant, issuer, resource } from './plan-login.js';
import { limitedText, type TokenSupplier } from './plan-provider.js';
import { identity, token, type Account, type PlanStore } from './plan-storage.js';

const jwtHeader = z.object({ alg: z.literal('RS256'), kid: token });
const jwtBody = z.object({
  ...identity, iss: z.literal(issuer), aud: z.union([z.string(), z.array(z.string())]),
  azp: z.string().optional(), exp: z.int(), nonce: z.string().optional(),
});
const jwks = z.object({ keys: z.array(z.object({
  kid: token, kty: z.string(), n: token.optional(), e: token.optional(),
  alg: z.string().optional(), use: z.string().optional(),
})).max(64) });
const payload = z.object({
  access_token: token, refresh_token: token, id_token: token.optional(),
  expires_in: z.int().positive().max(31_536_000),
  token_type: z.string().regex(/^bearer$/iu), scope: z.string().max(2048).optional(),
});

async function verifyIdentity(idToken: string, clientId: string, signal: AbortSignal, nonce?: string) {
  const parts = idToken.split('.');
  const [head, body, signature] = parts;
  if (parts.length !== 3 || !head || !body || !signature || parts.some(part => !/^[\w-]+$/u.test(part))) {
    throw new Error('Invalid identity');
  }
  const header = jwtHeader.parse(JSON.parse(Buffer.from(head, 'base64url').toString()));
  const response = await fetch(issuer + '/.well-known/jwks.json', { redirect: 'error', signal });
  const { keys } = jwks.parse(JSON.parse(await limitedText(response, 128_000)));
  const key = keys.find(k => k.kid === header.kid && k.kty === 'RSA' && (!k.use || k.use === 'sig')
    && (!k.alg || k.alg === 'RS256'));
  if (!key?.n || !key.e) throw new Error('Missing signing key');
  const publicKey = createPublicKey({ format: 'jwk', key: { kty: 'RSA', n: key.n, e: key.e } });
  if (!verify('RSA-SHA256', Buffer.from(head + '.' + body), publicKey, Buffer.from(signature, 'base64url'))) {
    throw new Error('Invalid signature');
  }
  const claims = jwtBody.parse(JSON.parse(Buffer.from(body, 'base64url').toString()));
  const audience = Array.isArray(claims.aud) ? claims.aud : [claims.aud];
  if (claims.exp * 1000 <= Date.now() || !audience.includes(clientId)
      || ((audience.length > 1 || claims.azp !== undefined) && claims.azp !== clientId)
      || (nonce && claims.nonce !== nonce)) throw new Error('Invalid account binding');
  return { sub: claims.sub, email: claims.email };
}

async function exchange(clientId: string, values: Record<string, string>, previous?: Account, nonce?: string) {
  const signal = AbortSignal.timeout(15_000);
  const response = await fetch(issuer + '/api/accounts/oauth/token', {
    method: 'POST', signal, redirect: 'error', body: new URLSearchParams({ ...values, client_id: clientId, resource }),
  });
  const data = payload.parse(JSON.parse(await limitedText(response, 128_000)));
  const info = data.id_token ? await verifyIdentity(data.id_token, clientId, signal, nonce) : undefined;
  if ((nonce && !info) || (previous && info && previous.sub !== info.sub)) throw new Error('Account mismatch');
  const id = data.id_token ?? previous?.credentials?.id;
  const person = info ?? previous;
  const scopes = data.scope?.split(/ +/u).filter(Boolean) ?? (nonce ? [] : previous?.credentials?.scopes);
  if (!person || !id || !scopes?.includes('chatgpt.tokens.use.direct') || !scopes.includes('resource.invoke')) {
    throw new Error('Plan usage disabled');
  }
  return {
    clientId, sub: person.sub, email: person.email,
    credentials: { refresh: data.refresh_token, access: data.access_token, id,
      expires: Date.now() + data.expires_in * 1000, scopes },
  };
}

export async function signIn(store: PlanStore, account?: Account, browser?: (url: string) => Promise<void>) {
  const { accounts, host } = store.data;
  if (account ? !accounts.includes(account) : accounts.length >= 16) throw new Error('Invalid registration');
  const auth = await grant(host, account, browser);
  if (!account && accounts.some(item => item.clientId === auth.clientId)) throw new Error('Already registered');
  const verified = await exchange(auth.clientId, {
    grant_type: 'authorization_code', code: auth.code, code_verifier: auth.verifier, redirect_uri: auth.redirect,
  }, account, auth.nonce);
  if (account) Object.assign(account, verified);
  else accounts.push(verified);
  store.save();
  return account ?? verified;
}

export function accessToken(store: PlanStore, account: Account): TokenSupplier {
  let renewing: Promise<void> | undefined;
  // Do not cancel another request's rotation. Persist the replacement even if a caller cancelled.
  return async signal => {
    signal.throwIfAborted();
    if (!store.data.accounts.includes(account) || !account.credentials) throw new Error('Session unavailable');
    if (account.credentials.expires <= Date.now() + 60_000) {
      renewing ??= store.track(exchange(account.clientId, {
        grant_type: 'refresh_token', refresh_token: account.credentials.refresh,
      }, account).then(next => {
        Object.assign(account, next);
        store.save();
      }).catch(() => {
        delete account.credentials;
        store.save();
        throw new Error('Sign in again to renew plan access');
      }).finally(() => { renewing = undefined; }));
      await renewing;
    }
    signal.throwIfAborted();
    return account.credentials.access;
  };
}

export async function signOut(store: PlanStore, account: Account) {
  if (!store.data.accounts.includes(account) || !account.credentials) throw new Error('Session unavailable');
  const body = new URLSearchParams({ token: account.credentials.refresh,
    token_type_hint: 'refresh_token', client_id: account.clientId });
  let confirmed = false;
  for (let attempt = 0; attempt < 2; attempt++) {
    if (attempt) await delay(750);
    try {
      const response = await fetch(issuer + '/api/accounts/oauth/revoke', {
        method: 'POST', redirect: 'error', signal: AbortSignal.timeout(10_000), body,
      });
      await response.body?.cancel();
      confirmed = response.status === 200;
      if (response.status < 500) break;
    } catch { /* one retry on transport failure */ }
  }
  delete account.credentials;
  store.save();
  return confirmed;
}
