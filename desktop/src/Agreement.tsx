import { useState } from 'react';
import { Check, ExternalLink, FileCheck2 } from 'lucide-react';
import type { Monitor } from './monitor';
import { openEula } from './runtime';

export function Agreement({ monitor: m }: { monitor: Monitor }) {
  const [checked, agree] = useState(false);
  const [failure, fail] = useState('');
  const host = m.host;
  if (m.file || !host || host.eulaAccepted) return null;

  async function review() {
    fail('');
    try {
      await openEula();
    } catch {
      fail('Could not open the browser. Copy the agreement address into your browser to review it.');
    }
  }

  async function save() {
    if (!checked || !m.canAccept) return;
    fail('');
    try {
      await m.saveAcceptance();
      agree(false);
    } catch (error) {
      fail(error instanceof Error ? error.message : 'Could not save acceptance for this installation.');
    }
  }

  return <section className="panel padded agreement">
    <h2><FileCheck2 size={18} />Minecraft End User License Agreement</h2>
    <p>Review the official agreement before starting a dedicated server. Acceptance applies only to this local installation.</p>
    <div className="row wrap">
      <button onClick={() => void review()}><ExternalLink size={14} />Read in browser</button>
      <code>https://www.minecraft.net/en-us/eula</code>
    </div>
    <p className="wraptext">{host.eulaPath}</p>
    {host.packaged ? <>
      <label className="row">
        <input type="checkbox" checked={checked} disabled={!m.canAccept} onChange={e => agree(e.currentTarget.checked)} />
        I have read and accept the Minecraft EULA for this installation.
      </label>
      <button className="primary" disabled={!checked || !m.canAccept} onClick={() => void save()}>
        <Check size={14} />{m.busy ? 'Saving…' : 'Save acceptance'}
      </button>
    </> : <p>For this development checkout, follow the server setup instructions in the repository README.</p>}
    {failure && <div role="alert" className="alert">{failure}</div>}
    <small>NOT AN OFFICIAL MINECRAFT PRODUCT. NOT APPROVED BY OR ASSOCIATED WITH MOJANG OR MICROSOFT.</small>
  </section>;
}
