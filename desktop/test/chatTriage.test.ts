import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  chatCounts, chatFilters, chatState, chip, filterChat, publicChat, type PublicMessage,
} from '../src/chatTriage.ts';
import { LaunchSchema } from '../src/data.ts';

const worldId = '099f59aa-b213-3acf-a8b9-2b42de59e123';
const base = { sender: 'Sam', reason: 'unaddressed', sentAt: 1000, label: null, failure: null };
const rows = [
  { ...base, id: '9516b90b-b1b5-4fcc-9b7e-dc085af7fb01', text: "there's a creeper behind your house", status: 'classified',
    category: 'danger', confidence: 0.92, label: 'Creeper near base' },
  { ...base, id: '9516b90b-b1b5-4fcc-9b7e-dc085af7fb02', text: 'anyone want to trade iron for wool?', status: 'classified',
    category: 'trade', confidence: 0.81, reason: 'no_reply' },
  { ...base, id: '9516b90b-b1b5-4fcc-9b7e-dc085af7fb03', text: 'lol nice build', status: 'pending', category: null, confidence: null },
  { ...base, id: '9516b90b-b1b5-4fcc-9b7e-dc085af7fb04', text: 'brb dinner', status: 'unclassified', category: null,
    confidence: null, failure: 'invalid_response' },
];
const chat = { enabled: true, state: 'ready', model: 'tiny:1b', waiting: 1, skipped: 0, received: 4, classified: 2,
  unclassified: 1, duplicates: 0, rejected: 0, overflow: 0, preempted: 0, messages: rows };
const raw = (value: unknown = chat, world = worldId) => ({ version: 1, worldId: world, timestamp: 1, agents: {}, chat: value });

test('chat categories come only from the fresh feed for the current world', () => {
  const feed = publicChat(raw(), { worldId });
  assert.ok(feed);
  assert.equal(feed.messages.length, 4);
  assert.equal(chatState(feed), 'Local model · tiny:1b');
  assert.equal(publicChat(raw(), null), null);
  assert.equal(publicChat(raw(chat, '00000000-0000-4000-8000-000000000001'), { worldId }), null);
  assert.equal(publicChat({ ...raw(), chat: undefined }, { worldId }), null);
  assert.equal(publicChat(raw({ ...chat, state: 'execute' }), { worldId }), null);
  // Individually invalid or inconsistent rows are dropped, never shown.
  const bad = [
    { ...rows[0], text: '§cformatted' }, { ...rows[0], id: 'not-a-uuid' }, { ...rows[0], sender: 'Bad Name' },
    { ...rows[0], category: 'command' }, { ...rows[0], confidence: 1.5 }, { ...rows[2], category: 'danger' },
    { ...rows[0], category: null }, { ...rows[0], label: 'x'.repeat(41) }, { ...rows[3], failure: 'Bad Code' },
  ];
  assert.equal(publicChat(raw({ ...chat, messages: [...bad, rows[1]] }), { worldId })?.messages.length, 1);
  assert.equal(chatState({ ...feed, enabled: false, state: 'off' }), 'Off');
  assert.equal(chatState({ ...feed, state: 'backoff' }), 'Ollama unavailable · retrying');
  assert.equal(chatState({ ...feed, state: 'no_model' }), 'No local model');
});

test('filters and chips describe categories without offering an action', () => {
  const feed = publicChat(raw(), { worldId });
  assert.ok(feed);
  const counts = chatCounts(feed.messages);
  assert.deepEqual(Object.keys(counts), [...chatFilters]);
  assert.equal(counts.all, 4);
  assert.equal(counts.danger, 1);
  assert.equal(counts.trade, 1);
  assert.equal(counts.building, 0);
  assert.equal(counts.pending, 1);
  assert.equal(counts.unclassified, 1);
  assert.deepEqual(filterChat(feed.messages, 'danger').map(m => m.text), ["there's a creeper behind your house"]);
  assert.deepEqual(filterChat(feed.messages, 'unclassified').map(m => m.text), ['brb dinner']);
  const [danger, trade, pending, unclassified] = feed.messages as [PublicMessage, PublicMessage, PublicMessage, PublicMessage];
  assert.deepEqual(chip(danger), { text: 'Danger', tone: 'danger', title: '92% confidence from the local model' });
  assert.equal(chip(trade).tone, 'amber');
  assert.equal(chip(pending).text, 'Categorizing');
  assert.deepEqual(chip(unclassified), { text: 'Unclassified', tone: '', title: 'Model output was invalid' });
  for (const message of feed.messages) assert.deepEqual(Object.keys(chip(message)).sort(), ['text', 'title', 'tone']);
});

test('the owner switch and classifier model are part of validated launch settings', () => {
  const launch = { model: 'default:latest', profile: 'balanced', performance: 'auto' };
  assert.equal(LaunchSchema.parse(launch).chatTriage, undefined);
  assert.deepEqual(LaunchSchema.parse({ ...launch, chatTriage: false, triageModel: 'tiny:1b' }),
    { ...launch, chatTriage: false, triageModel: 'tiny:1b' });
  assert.equal(LaunchSchema.parse({ ...launch, chatTriage: true, triageModel: null }).triageModel, null);
  for (const triageModel of ['host:cloud', 'x\nstop', 'tiny-local']) {
    assert.throws(() => LaunchSchema.parse({ ...launch, triageModel }));
  }
  assert.throws(() => LaunchSchema.parse({ ...launch, chatTriage: 'yes' }));
});
