import { gradeDrawing } from '../../../controller/src/drawing-grade.ts';
import type { GradeOrder, GradeReport } from './useHints.ts';

// The DOM typings describe the window. Only these two members of a worker are needed.
const scope=self as unknown as {onmessage:(e:MessageEvent<GradeOrder>)=>void;postMessage:(r:GradeReport)=>void};
scope.onmessage=({data:{review,options}})=>scope.postMessage(gradeDrawing(review,options).hints.map(hint=>hint.text));
