import { z } from 'zod';

/**
 * Informational categories for eligible signed public chat. The local controller
 * assigns them with Ollama. A category never starts a job, command or build. See ADR 0023.
 */
export const chatCategories = ['request', 'question', 'building', 'trade', 'danger', 'feedback', 'social', 'other'] as const;
export const ChatCategory = z.enum(chatCategories);
export type ChatCategory = z.infer<typeof ChatCategory>;
export const chatFilters = ['all', ...chatCategories, 'unclassified', 'pending'] as const;
export type ChatFilter = typeof chatFilters[number];

export const categoryLabels: Record<ChatCategory, string> = {
  request: 'Request', question: 'Question', building: 'Building idea', trade: 'Trade', danger: 'Danger',
  feedback: 'Feedback', social: 'Social', other: 'Other',
};
export const reasonLabels = {
  handled: 'Routed to the crew', unaddressed: 'Not addressed to the crew', dropped: 'The crew could not take it', no_reply: 'No agent replied',
  cancelled: 'Reply cancelled', fallback: 'Only a fallback reply',
} as const;
const failures: Record<string, string> = {
  invalid_response: 'Model output was invalid', deadline: 'Local model timed out', unavailable: 'Ollama was unavailable',
  wrong_model: 'Model is not installed', no_model: 'No local model', overflow: 'Too many messages at once',
};

const plain = (text: string) => !/[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}§]/u.test(text);
const count = z.int().nonnegative();
const row = z.object({
  id: z.uuid(), sender: z.string().regex(/^[A-Za-z0-9_]{1,16}$/u),
  text: z.string().min(1).max(256).refine(plain), reason: z.enum(['handled', 'unaddressed', 'dropped', 'no_reply', 'cancelled', 'fallback']),
  sentAt: z.int().nonnegative(), status: z.enum(['pending', 'classified', 'unclassified']),
  category: ChatCategory.nullable(), confidence: z.number().min(0).max(1).nullable(),
  label: z.string().max(40).refine(plain).nullable(), failure: z.string().regex(/^[a-z_]{1,32}$/u).nullable(),
});
export type PublicMessage = z.infer<typeof row>;
const feed = z.object({
  enabled: z.boolean(), state: z.enum(['ready', 'classifying', 'waiting', 'backoff', 'no_model', 'off']),
  model: z.string().max(128).nullable(), waiting: count, skipped: count, received: count, classified: count,
  unclassified: count, messages: z.array(z.unknown()).max(60),
});

export type PublicChat = Omit<z.infer<typeof feed>, 'messages'> & { messages: PublicMessage[] };

/**
 * Reads the chat section of the controller feed. The caller passes the already validated, fresh and
 * world-matched memory snapshot. Rows that fail validation are dropped individually.
 */
export function publicChat(raw: unknown, memory: { worldId: string } | null | undefined): PublicChat | null {
  if (!memory || !raw || typeof raw !== 'object' || (raw as { worldId?: unknown }).worldId !== memory.worldId) return null;
  const parsed = feed.safeParse((raw as { chat?: unknown }).chat);
  if (!parsed.success) return null;
  const messages = parsed.data.messages.flatMap(value => {
    const checked = row.safeParse(value);
    return checked.success && consistent(checked.data) ? [checked.data] : [];
  });
  return { ...parsed.data, messages };
}

function consistent(message: PublicMessage) {
  return message.status === 'classified' ? message.category !== null && message.confidence !== null
    : message.category === null && message.confidence === null && message.label === null;
}

export function matches(message: PublicMessage, filter: ChatFilter) {
  if (filter === 'all') return true;
  if (filter === 'pending' || filter === 'unclassified') return message.status === filter;
  return message.category === filter;
}

export const filterChat = (messages: readonly PublicMessage[], filter: ChatFilter) =>
  messages.filter(message => matches(message, filter));

/** Counts for every filter. Filters without messages stay available only while selected. */
export function chatCounts(messages: readonly PublicMessage[]) {
  return Object.fromEntries(chatFilters.map(filter => [filter, filterChat(messages, filter).length])) as Record<ChatFilter, number>;
}

export function chip(message: PublicMessage): { text: string; tone: string; title: string } {
  if (message.status === 'pending') return { text: 'Categorizing', tone: '', title: 'Waiting for the local model' };
  if (message.status === 'unclassified' || !message.category) {
    return { text: 'Unclassified', tone: '', title: failures[message.failure ?? ''] ?? 'No category' };
  }
  const confidence = Math.round((message.confidence ?? 0) * 100);
  return {
    text: categoryLabels[message.category], tone: message.category === 'danger' ? 'danger'
      : message.category === 'request' || message.category === 'trade' ? 'amber' : message.category === 'social' ? '' : 'good',
    title: confidence + '% confidence from the local model',
  };
}

export function chatState(chat: PublicChat) {
  if (!chat.enabled || chat.state === 'off') return 'Off';
  return {
    ready: chat.model ? 'Local model · ' + chat.model : 'Local model', classifying: 'Categorizing',
    waiting: 'Waiting for agents', backoff: 'Ollama unavailable · retrying', no_model: 'No local model', off: 'Off',
  }[chat.state];
}
