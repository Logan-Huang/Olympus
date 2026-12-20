import { z } from 'zod';

// Mirrors desktop/src/studio/concept.ts and Protocol.concept on the server.
// A concept is closed design data. The desktop composes every block locally.
export const palettes = ['rustic', 'cottage', 'coastal', 'modern', 'royal'] as const;
export const floorPatterns = ['boards', 'checker', 'border', 'tiles', 'stripes'] as const;
export const roomKits = ['lounge', 'dining', 'bedroom', 'kitchen', 'library', 'bar', 'workshop', 'garden'] as const;
export const StudioConcept = z.strictObject({
  archetype: z.enum(['castle', 'tower_house', 'cottage', 'manor', 'longhouse', 'chalet', 'courtyard']),
  massing: z.enum(['single', 'l', 't', 'u', 'courtyard', 'cluster']),
  roof: z.enum(['gable', 'hip', 'cross_gable', 'gambrel', 'mansard', 'flat']),
  cap: z.enum(['cone', 'pyramid', 'spire', 'battlement']),
  storeys: z.int().min(1).max(4),
  towers: z.int().min(0).max(6),
  windows: z.enum(['slit', 'paired', 'tall', 'arched']),
  ornament: z.enum(['plain', 'trimmed', 'ornate']),
  features: z.array(z.enum(['chimney', 'buttress', 'battlements', 'gatehouse', 'dormers', 'balcony', 'porch', 'bay',
    'arcade', 'banners', 'lanterns', 'ivy'])).max(5).refine(list => new Set(list).size === list.length),
  // The interior: one palette, one floor pattern and up to three room kits. The desktop always adds a bedroom.
  palette: z.enum(palettes),
  floor: z.enum(floorPatterns),
  rooms: z.array(z.enum(roomKits)).max(3).refine(list => new Set(list).size === list.length),
});
export type StudioConcept = z.infer<typeof StudioConcept>;

export function conceptCode(c: StudioConcept) {
  return [c.archetype, c.massing, c.roof, c.cap, c.storeys, c.towers, c.windows, c.ornament,
    c.features.length ? c.features.join('+') : 'none', c.palette, c.floor, c.rooms.length ? c.rooms.join('+') : 'none'].join('/');
}

export function parseConceptCode(code: string): StudioConcept | undefined {
  if (code.length > 160 || !/^[a-z_0-9/+]+$/u.test(code)) return undefined;
  const parts = code.split('/');
  if (parts.length !== 12 || !/^\d$/u.test(parts[4]!) || !/^\d$/u.test(parts[5]!)) return undefined;
  const [archetype, massing, roof, cap, storeys, towers, windows, ornament, list, palette, floor, rooms] = parts;
  return StudioConcept.safeParse({ archetype, massing, roof, cap, storeys: Number(storeys), towers: Number(towers),
    windows, ornament, features: list === 'none' ? [] : list!.split('+'), palette, floor,
    rooms: rooms === 'none' ? [] : rooms!.split('+') }).data;
}

/** Canonical code only, so the server and desktop can compare it byte for byte. */
export const ConceptCode = z.string().max(160).refine(code => {
  const concept = parseConceptCode(code);
  return !!concept && conceptCode(concept) === code;
});

/** The desktop appends this marker to a Studio draft envelope to ask for a concept. */
export const conceptMarker = / · Concept(?: unlike ([a-z0-9_/+]{1,160}))?$/u;
