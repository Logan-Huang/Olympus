import type { ReadCredential, Service } from './api.js';

export async function entry(service: Service) {
  // Load the native binding only on explicit use. Linux must have a persistent Secret Service.
  const { AsyncEntry } = await import('@napi-rs/keyring');
  return new AsyncEntry('dev.olympus.inference', service, { linux: { store: 'secret-service' } });
}

export const readCredential: ReadCredential = async (service, signal) => {
  const credential = await entry(service);
  signal.throwIfAborted();
  return credential.getPassword(signal);
};
