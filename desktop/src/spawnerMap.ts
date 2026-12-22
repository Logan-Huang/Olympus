import { humanize, type TechnicalView } from './data.ts';

type Sighting = TechnicalView['spawners'][number];

export function spawnerPins(sightings: Sighting[] = [], dimension: string | undefined) {
  return sightings.filter(s => s.dimension === dimension).map(s => {
    const title = (s.mob === 'unknown' ? 'Monster' : humanize(s.mob)) + ' spawner';
    const coordinates = [s.x, s.y, s.z].join(', ');
    return { ...s, id: s.dimension + '/' + coordinates, title, coordinates,
      label: title + ' at ' + coordinates + ' · Seen by ' + s.witness };
  });
}

// The current farm builder only accepts Overworld anchors and these two ordinary mobs.
export function farmAnchor(s: Sighting) {
  return s.dimension === 'minecraft:overworld' && (s.mob === 'skeleton' || s.mob === 'zombie');
}
