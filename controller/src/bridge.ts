import { createHmac, randomBytes, timingSafeEqual } from 'node:crypto';
import { once } from 'node:events';
import { createServer, type Socket } from 'node:net';
import { z } from 'zod';
import { ArchitectureCommand, CommandError, CommandSchema, designLimits, ExperienceSchema, IdSchema, OutcomeSchema, ReportConflict } from './contracts.js';
import { EventSchema, type OlympusEngine } from './engine.js';
import { UnansweredSchema } from './chat-triage.js';

// One frame holds the largest design request or drawing. ControllerLink.java has the same number.
const maxBytes = designLimits.frame;
const maxRequests = 32;
const hex = z.string().regex(/^[0-9a-f]{64}$/u);
const hello = z.strictObject({ type: z.literal('hello'), version: z.literal(1), nonce: hex, proof: hex });
const frame = z.discriminatedUnion('type', [
  z.strictObject({ type: z.literal('ping') }),
  z.strictObject({ type: z.literal('world'), worldId: IdSchema }),
  z.strictObject({ type: z.literal('cancel'), requestId: IdSchema }),
  z.strictObject({ type: z.literal('experience'), experience: ExperienceSchema }),
  z.strictObject({ type: z.literal('outcome'), outcome: OutcomeSchema }),
  z.strictObject({ type: z.literal('request'), request: CommandSchema }),
  z.strictObject({ type: z.literal('playerChat'), request: CommandSchema }),
  z.strictObject({ type: z.literal('dialogue'), request: CommandSchema }),
  z.strictObject({ type: z.literal('architecture'), request: ArchitectureCommand }),
  z.strictObject({ type: z.literal('situation'), request: EventSchema }),
  z.strictObject({ type: z.literal('unanswered'), message: UnansweredSchema }),
]);
// A malformed chat frame is dropped and counted. It never closes the authenticated link.
const unanswered = z.object({ type: z.literal('unanswered') });
type Query = Extract<z.output<typeof frame>, { request: unknown }>;
const identifiable = z.object({ type: z.enum(['request', 'playerChat', 'dialogue', 'architecture', 'situation']), request: z.object({ requestId: IdSchema }) });

export interface Bridge {
  readonly port: number;
  readonly token: string;
  close(): Promise<void>;
}

// Never decode a partial UTF-8 sequence. Retain no more than one frame between reads.
function readFrames(socket: Socket, receive: (value: unknown) => void) {
  const decoder = new TextDecoder('utf-8', { fatal: true });
  const buffer = Buffer.alloc(maxBytes);
  let offset = 0;
  socket.on('data', (chunk: Buffer) => {
    try {
      let start = 0;
      while (!socket.destroyed && start < chunk.length) {
        const newline = chunk.indexOf(10, start);
        const end = newline < 0 ? chunk.length : newline;
        if (offset + end - start > maxBytes) {
          socket.destroy();
          return;
        }
        offset += chunk.copy(buffer, offset, start, end);
        if (newline < 0) return;
        const parsed: unknown = JSON.parse(decoder.decode(buffer.subarray(0, offset)));
        receive(parsed);
        start = end + 1;
        offset = 0;
      }
    } catch {
      // Includes malformed UTF-8/JSON and outcomes for unknown proposals. Do not reflect payloads.
      socket.destroy();
    }
  });
}

type Observe = (worldId: string, agentId?: string) => void;

function session(socket: Socket, engine: OlympusEngine, observe: Observe, authenticate: (input: z.infer<typeof hello>) => string | null) {
  let authenticated = false;
  const pending = new Map<string, AbortController>();
  const timer = setTimeout(() => socket.destroy(), 2_000);

  function stop() {
    clearTimeout(timer);
    for (const controller of pending.values()) controller.abort();
    pending.clear();
  }
  socket.once('close', stop);
  socket.once('end', stop);
  socket.on('error', () => socket.destroy());

  function send(value: object) {
    if (!socket.writable || socket.destroyed) return;
    const line = JSON.stringify(value);
    if (Buffer.byteLength(line) > maxBytes || socket.writableLength > 2 * maxBytes) {
      socket.destroy();
      return;
    }
    socket.write(line + '\n');
  }

  async function request(input: Query) {
    const { requestId } = input.request;
    if (pending.has(requestId) || pending.size >= maxRequests) {
      send({ type: 'error', requestId, reason: 'busy' });
      return;
    }
    const controller = new AbortController();
    pending.set(requestId, controller);
    try {
      const proposal = await (input.type === 'situation'
        ? engine.evaluateSituation(input.request, controller.signal)
        : input.type === 'architecture'
          ? engine.designArchitecture(input.request, controller.signal)
        : input.type === 'playerChat'
          ? engine.playerDialogue(input.request, controller.signal)
        : input.type === 'dialogue'
          ? engine.generateDialogue(input.request, controller.signal)
          : engine.interpretCommand(input.request, controller.signal));
      if (!controller.signal.aborted) send({ type: 'proposal', proposal });
    } catch (error) {
      if (controller.signal.aborted) return;
      const reason = error instanceof CommandError ? error.code : 'internal';
      send({ type: 'error', requestId, reason });
    } finally {
      if (pending.get(requestId) === controller) pending.delete(requestId);
    }
  }

  /**
   * A repeated ID with different facts keeps the first report and the link. Every other failure, such as an
   * outcome for an unknown proposal, still closes it.
   */
  function report(agentId: string, id: string, save: () => void) {
    try {
      save();
      return true;
    } catch (error) {
      if (!(error instanceof ReportConflict)) throw error;
      console.warn(`event=report_conflict kind=${error.kind} agent=${agentId} id=${id} action=ignored`);
      return false;
    }
  }

  readFrames(socket, value => {
    if (!authenticated) {
      const result = hello.safeParse(value);
      const proof = result.success && authenticate(result.data);
      if (!proof) {
        socket.destroy();
        return;
      }
      authenticated = true;
      clearTimeout(timer);
      send({ type: 'ready', version: 1, proof });
      return;
    }
    const parsed = frame.safeParse(value);
    if (!parsed.success) {
      if (unanswered.safeParse(value).success) {
        engine.unansweredChat(undefined);
        return;
      }
      const ref = identifiable.safeParse(value);
      if (!ref.success) socket.destroy();
      else send({ type: 'error', requestId: ref.data.request.requestId, reason: 'invalid' });
      return;
    }
    const message = parsed.data;
    switch (message.type) {
      case 'world':
        observe(message.worldId);
        break;
      case 'ping':
        send({ type: 'pong' });
        break;
      case 'cancel':
        pending.get(message.requestId)?.abort();
        pending.delete(message.requestId);
        break;
      case 'situation':
      case 'architecture':
      case 'playerChat':
      case 'dialogue':
      case 'request':
        void request(message);
        break;
      case 'experience': {
        const { worldId, agentId, eventId } = message.experience;
        if (report(agentId, eventId, () => engine.experience(message.experience))) observe(worldId, agentId);
        break;
      }
      case 'outcome': {
        const { agentId, requestId } = message.outcome;
        report(agentId, requestId, () => engine.recordOutcome(message.outcome));
        break;
      }
      case 'unanswered':
        engine.unansweredChat(message.message);
        break;
    }
  });
}

/** One trusted server per launch. Reconnecting invalidates the previous session and its work. */
export async function listenBridge(engine: OlympusEngine, observe: Observe = () => {}): Promise<Bridge> {
  const token = randomBytes(32).toString('hex');
  const accepted = new Set<string>();
  const sockets = new Set<Socket>();
  let active: Socket | undefined;
  const server = createServer({ noDelay: true }, socket => {
    sockets.add(socket);
    socket.once('close', () => sockets.delete(socket));
    session(socket, engine, observe, ({ nonce, proof }) => {
      if (accepted.has(nonce) || accepted.size >= 4096) return null;
      const expected = createHmac('sha256', token).update('java:' + nonce).digest();
      if (!timingSafeEqual(expected, Buffer.from(proof, 'hex'))) return null;
      accepted.add(nonce);
      active?.destroy();
      active = socket;
      return createHmac('sha256', token).update('node:' + nonce).digest('hex');
    });
  });
  server.maxConnections = 4;
  server.listen({ port: 0, host: '127.0.0.1', exclusive: true, backlog: 4 });
  await once(server, 'listening');
  const address = server.address();
  if (!address || typeof address === 'string') throw new Error('Missing bridge address');
  return {
    port: address.port,
    token,
    async close() {
      const closed = once(server, 'close');
      server.close();
      for (const socket of sockets) socket.destroy();
      await closed;
    },
  };
}
