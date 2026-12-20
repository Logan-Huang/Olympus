import { invoke, isTauri } from '@tauri-apps/api/core';
import { installTiles } from './localTiles';
import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { App } from './App';
import './style.css';

async function boot() {
  if (isTauri()) {
    try { installTiles(await invoke('installed_textures')); }
    catch { /* Local previews work without a game installation. */ }
  }
  createRoot(document.getElementById('root')!).render(<StrictMode><App /></StrictMode>);
}
void boot();
