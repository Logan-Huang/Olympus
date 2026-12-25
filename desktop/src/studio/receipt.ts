import { z } from 'zod';
import { drawingLimits, type Drawing } from '../../../controller/src/house-drawing.ts';

export type { Drawing };
/** What one request and its answer may hold, see designLimits in controller/src/contracts.ts. */
export const requestLimits={message:8000,brief:2000,receipt:48_064} as const;

const {min,max,strokes,minStrokes}=drawingLimits.section;
const side=z.int().min(min).max(max);
export const DrawingReceipt=z.strictObject({
  type:z.literal('drawing'),title:z.string().regex(/^[A-Za-z0-9][A-Za-z0-9 '-]{0,63}$/).optional(),width:side,depth:side,
  strokes:z.array(z.string().max(200).regex(/^[\x20-\x7e]+$/)).min(minStrokes).max(strokes),
});
