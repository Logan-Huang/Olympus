import { z } from 'zod';
import { District, StudioStyle } from './contracts.js';

// The site protocol allows 4096 bytes of remote input. Keep every measured segment and
// every home in that envelope. This explicit projection excludes identities and chat.
export function districtContext(d: District): string {
  return JSON.stringify({
    focus: d.focus, stage: d.stage, wood: d.wood, boards: d.boards, stone: d.stone,
    surroundings: d.surroundings,
    homes: d.homes.map(h => [h.east, h.up, h.south]),
    candidates: d.candidates.map(c =>
      [c.group, c.kind, c.east, c.up, c.south, c.endEast, c.endSouth, c.effort]),
  });
}

export function districtVote(d: District) {
  const ids = [...new Set(d.candidates.map(c => c.group))];
  const required = d.focus !== 'town' && d.focus !== 'detail';
  const order = z.array(z.literal(ids)).min(1).max(Math.min(ids.length, 12))
    .refine(groups => new Set(groups).size === groups.length && (!required || groups.includes(0)))
    .meta({ uniqueItems: true, ...(required && { contains: { const: 0 } }) });
  return z.strictObject({ action: z.strictObject({
    type: z.literal('design'), style: StudioStyle, wood: z.literal(d.wood),
    width: z.literal(7), depth: z.literal(7), turns: z.literal(-1), district: order,
  }) });
}

export function districtPrompt(d: District) {
  const format = z.toJSONSchema(districtVote(d), { target: 'draft-7' });
  const focus = {
    town: 'Start with a connected route from the center to homes. Cross a stream only with a surveyed bridge. Follow the busiest route with entrance details and lighting. Add a wall only if the approaches stay clear.',
    detail: 'Choose a small cluster close to the center. Place benches by a view, gardens beside a porch and lamps at turns. Leave walkways clear. Avoid repeating identical details at every house.',
    path: 'Include group 0 for the requested route. Prioritize direct links between thresholds. Use other groups only for connections or details on the route.',
    bridge: 'Include group 0 for the requested crossing. Connect both landings to usable paths before adding lamps. Avoid disconnected crossings.',
    wall: 'Include group 0 for the requested enclosure. Keep entrances and paths usable, with lighting near the approach. Leave room to expand.',
  }[d.focus];
  return { format, output: 192, system: [
    'Plan a walkable Java survival district around the survey center. Return exactly one JSON design in the schema. The fixed dimensions and turns are protocol constants. No commands, coordinates, invented groups or extra fields in the reply.',
    'Each home entrance is [east,up,south] relative to the center. Each candidate is [group,kind,east,up,south,endEast,endSouth,effort]. The endpoints are both included. East and south increase right and down. A candidate can be a point or a segment.',
    'Choose one to twelve groups. Put only their IDs in district, once each in construction order. IDs are the first column and may skip numbers. A group includes ALL of its segments. A route or enclosure stays together. Avoid overlapping groups, blocked doors and isolated features.',
    focus,
    'If present the 13-row map is north up, west to east, two blocks per sample, centered on the request. 0..9 then a..z mean relative heights, W water, T trees, L lava, ? unknown. Prefer surveyed routes following contours. Avoid lava and costly cuts. The measured segments take precedence over the map.',
    'Choose one shared Studio style. Hearth suits warm timber and evenly crenellated walls, Tide a waterside crossing and paired battlements, Briar a garden court and widely spaced battlements. Use seats, gardens and lamps to frame open spaces and entrances, with clear paths between them. Keep the surveyed wood.',
    'Compare group costs by summing effort. Early on, spend scarce boards and stone first on access. In the middle stage link the busiest approaches. Later add depth with coordinated entrance details, seating and a perimeter. Stock is a planning clue. Never claim work or resources.',
    JSON.stringify(format),
  ].join('\n') };
}
