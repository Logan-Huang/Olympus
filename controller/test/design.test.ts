import assert from 'node:assert/strict';
import { test } from 'node:test';
import { parseBrief } from '../src/design.js';
import { Design, Style, Wood } from '../src/contracts.js';
import { parsePlan, prompt, type ReasoningInput } from '../src/reasoning.js';

test('Studio fixes the survival footprint while Astra chooses an estate, mirrored bay and entrance', () => {
  for (const [tier,width,depth] of [['Cottage',7,7],['Gallery',11,7],['Manor',15,9]] as const) {
    const brief=parseBrief('Studio '+tier+' · A carved entrance · Map '+'0'.repeat(13));
    assert.ok(brief?.studio);
    assert.deepEqual(parseBrief('Studio draft '+tier+' · A different house'),brief);
    const input:ReasoningInput={task:'architecture',context:'{}',memories:[],fixed:brief.fixed,studio:true};
    const action={type:'design',style:'tidewest',width,depth,wood:'spruce',turns:2,
      studio:{facade:'clock',skyline:'grand',garden:'rose'}};
    assert.match(prompt(input).system,/tidewest/);
    const local={...input,palette:{panels:['tuff','stone_bricks'],tiles:['cobbled_deepslate'],woods:['spruce' as const]}};
    const finished={...action,finish:{panel:'tuff',tile:'cobbled_deepslate'}};
    assert.deepEqual(parsePlan(local,{action:finished}),finished);
    assert.throws(()=>parsePlan(input,{action:finished}),/invalid_response/);
    for (const panel of ['beacon','netherite_block','cobbled_deepslate','unknown'])
      assert.throws(()=>parsePlan(local,{action:{...action,finish:{...finished.finish,panel}}}),/invalid_response/);
    assert.deepEqual(parsePlan(input,{action}),action);
    for (const change of [{width:width===7?11:7},{plot:0},{roof:'cobblestone'},{style:'medieval'},
      {studio:undefined},{studio:{...action.studio,extra:true}},{studio:{...action.studio,facade:'arbitrary'}}]) {
      assert.throws(()=>parsePlan(input,{action:{...action,...change}}),/invalid_response/);
    }
    assert.throws(()=>parsePlan({...input,studio:false},{action}),/invalid_response/);
  }
});

test('Studio Custom fixes each axis, north door and explicit material choices through schema and receipt', () => {
  for (const [width,depth] of [[19,34],[34,19],[64,64],[7,8]] as const) {
    const text='Custom '+width+'x'+depth+' · Use a tall gable 9x7 · Current settings tide right clock grand rose timber spruce panel tuff tile cobbled_deepslate · Map '+Array(13).fill('0'.repeat(13)).join(' ');
    const brief=parseBrief('Studio '+text);
    assert.ok(brief?.studio);
    assert.deepEqual(parseBrief('Studio draft '+text),brief);
    assert.deepEqual(brief.fixed,{width,depth,turns:0,wood:'spruce',finish:{panel:'tuff',tile:'cobbled_deepslate'}});
    assert.ok(Design.safeParse(brief.local).success);
    const input:ReasoningInput={task:'architecture',context:'{}',memories:[],studio:true,fixed:brief.fixed,
      palette:{panels:['tuff','stone_bricks'],tiles:['cobbled_deepslate','cobblestone'],woods:['spruce','oak']}};
    const props=JSON.parse(JSON.stringify(prompt(input).format)).properties.action.properties;
    assert.equal(props.width.const,width);
    assert.equal(props.depth.const,depth);
    assert.equal(props.wood.const,'spruce');
    assert.equal(props.turns.const,0);
    assert.equal(props.finish.properties.panel.const,'tuff');
    const action={...brief.local,style:'tidewest'};
    assert.deepEqual(parsePlan(input,{action}),action);
    for (const change of [{turns:-1},{width:18},{depth:23},{wood:'oak'},{finish:undefined},
      {finish:{panel:'stone_bricks',tile:'cobbled_deepslate'}},{finish:{panel:'tuff',tile:'cobblestone'}}])
      assert.throws(()=>parsePlan(input,{action:{...action,...change}}),/invalid_response/);
  }
  for(const size of ['11x7','7x7','15x9','6x34','34x6','65x7','7x65','19.5x34','-19x34','34x','19x34x12'])
    assert.equal(parseBrief('Studio Custom '+size+' · Cottage'),null);
  const suffix=' · Current settings hearth left timber twin meadow timber dark_oak panel mixed tile cobblestone';
  assert.deepEqual(parseBrief('Studio Gallery · Make it warmer.'+suffix)?.fixed,
    {width:11,depth:7,wood:'dark_oak',finish:{tile:'cobblestone'}});
  assert.deepEqual(parseBrief('Studio Custom 19x34 · House'+suffix.replace('timber twin ',''))?.fixed,
    {width:19,depth:34,turns:0,wood:'dark_oak',finish:{tile:'cobblestone'}});
  assert.equal(parseBrief('Studio Custom 9x9 · House'+suffix.replace('dark_oak','oak_planks')),null);
  assert.equal(parseBrief('Studio Custom 9x9 · House'+suffix.replace('mixed','lava;')),null);
});

test('house requests from the desktop use supported survival footprints', () => {
  assert.equal(parseBrief('Can we go build a house')?.local.style, 'rustic');
  assert.equal(parseBrief('Go build a giant house for all of us')?.local.width, 15);
  assert.equal(parseBrief('Build a spacious house for the crew')?.local.width, 15);
  assert.equal(parseBrief('A small house')?.local.width, 7);
  assert.equal(parseBrief('Early game starter wooden house with a gable and boarded floor')?.local.depth, 7);
  assert.equal(parseBrief('A tiny house')?.local.width, 5);
  assert.equal(parseBrief('A middle game house with a pantry and a recessed kitchen')?.local.width, 11);
  assert.equal(parseBrief('A late game shared lodge with lanterns')?.local.width, 15);
  const brief = parseBrief('Design a medieval birch house with covered porches and a steep gabled roof');
  assert.deepEqual(brief?.fixed, { style: 'medieval', width: 11, depth: 7, wood: 'birch' });
  assert.ok(brief);
  const input: ReasoningInput = { task: 'architecture', fixed: brief.fixed, context: '{}', memories: [] };
  const spec = JSON.parse(JSON.stringify(prompt(input).format)).properties.action.properties;
  assert.equal(spec.width.const, 11);
  assert.equal(spec.depth.const, 7);
  assert.deepEqual(parsePlan(input, { action: brief.local }), brief.local);
  assert.throws(() => parsePlan(input, { action: { ...brief.local, width: 5 } }), /invalid_response/);
});

test('explicit design requirements survive natural phrases, wood names and terrain alignment', () => {
  const brief = parseBrief('Design a 5 by 7 Japanese house in dark oak. Choose an entrance that suits the terrain.');
  assert.deepEqual(brief?.fixed, { width: 5, depth: 7, style: 'japanese', wood: 'dark_oak', turns: -1 });
  assert.deepEqual(brief?.local, { type: 'design', ...brief?.fixed });
  assert.deepEqual(parseBrief('A Nordic shelter in pale_oak with auto-rotation')?.fixed,
    { style: 'nordic', wood: 'pale_oak', turns: -1 });
  assert.deepEqual(parseBrief('7×6 Greek house with automatic terrain alignment')?.fixed,
    { style: 'greek', width: 7, depth: 6, turns: -1 });
  assert.deepEqual(parseBrief('Watchtower')?.local, { type: 'design', width: 7, depth: 7,
    style: 'watchtower', wood: 'oak', turns: -1 });
  assert.deepEqual(parseBrief('A welcoming house near a forest')?.fixed, { width: 11, depth: 7 });
  assert.deepEqual(parseBrief('7 blocks wide and 6 blocks deep modern shelter')?.fixed,
    { style: 'modern', width: 7, depth: 6 });
});

test('fixed entrances match clockwise blueprint rotation, including north and explicit terrain mode', () => {
  for (const [rotation, expected] of [
    ['north-facing', 0], ['face east', 1], ['entrance facing south', 2], ['door towards west', 3],
    ['rotate 0 degrees', 0], ['rotate 90° clockwise', 1], ['two', null], ['rotate 180', 2],
    ['3 quarter turns', 3], ['turns -1', -1], ['terrain-aware orientation', -1], ['auto', -1],
  ] as const) {
    const brief = parseBrief('Design a 7-by-6 Japanese house in dark oak, ' + rotation);
    if (expected === null) assert.equal(brief, null);
    else assert.equal(brief?.fixed.turns, expected, rotation);
  }
});

test('ambiguous, impossible or unsupported briefs fail closed before inference', () => {
  for (const bad of [
    'Design a 9x7 medieval house', '11x5 house', '11x7 watchtower', 'modern 6 by 7', '5x6x3 house', '5.5x7 house',
    'Cottage width 5 width 7', 'Nordic 7x6 and 5x7', 'A 5x7 watchtower', 'A 7x6 tower',
    'Design a Victorian house', 'Steampunk style 5x5', 'A 5x5 house in bauhaus style',
    'A space station in the style of Gaudi', 'medieval and modern cottage', 'Gothic fantasy villa',
    'oak or birch hut', 'spruce and dark oak shelter', '5x6 cabin in cedar', 'a tower made of marble',
    'rotate 45 degrees Nordic house', 'Greek house, face north and south', 'Greek hut, auto rotate and face west',
    'Greek home facing southwest', '7x6 cottage rotate -90', 'a hut rotate -90°', 'a 7x-5 house', '7x6 house, turns 5', 'collect 3 logs',
  ]) assert.equal(parseBrief(bad), null, bad);
});

test('the model only chooses unspecified fields and cannot override fixed values or tower dimensions', () => {
  const brief = parseBrief('Design a 5x5 medieval oak house.');
  assert.ok(brief);
  const input: ReasoningInput = { task: 'architecture', fixed: brief.fixed, context: '{}', memories: [] };
  const fields = JSON.parse(JSON.stringify(prompt(input).format)).properties.action.properties;
  for (const [name, value] of Object.entries(brief.fixed)) assert.equal(fields[name].const, value);
  assert.deepEqual(fields.turns.enum, [-1, 0, 1, 2, 3]);
  assert.deepEqual(parsePlan(input, { action: { ...brief.local, turns: 2 } }), { ...brief.local, turns: 2 });
  for (const changed of [{ width: 7 }, { depth: 6 }, { wood: 'spruce' }, { style: 'nordic' }]) {
    assert.throws(() => parsePlan(input, { action: { ...brief.local, ...changed } }), /invalid_response/);
  }
  for (const turns of [-1, 0, 3] as const) {
    const fixed = { turns, width: 5 as const };
    const spec = JSON.parse(JSON.stringify(prompt({ ...input, fixed }).format)).properties.action.properties;
    assert.equal(spec.turns.const, turns);
    assert.equal(spec.style.enum.includes('watchtower'), false);
    assert.throws(() => parsePlan({ ...input, fixed }, { action: { ...brief.local, turns: 1 } }), /invalid_response/);
  }
});

test('stone roof briefs keep the actual future bill even when the pack is empty', () => {
  const brief = parseBrief('Design a furnished spruce house with a deepslate roof');
  assert.ok(brief);
  assert.equal(brief.local.roof, 'cobbled_deepslate');
  assert.equal(brief.local.width, 11);
  assert.equal(brief.local.depth, 7);
  const request = prompt({ task: 'architecture', fixed: brief.fixed, context: '{}', memories: [] });
  assert.equal(JSON.parse(JSON.stringify(request.format)).properties.action.properties.roof.const, 'cobbled_deepslate');
  assert.equal(parseBrief('Design an oak home with a cobble roof')?.local.roof, 'cobblestone');
  assert.equal(parseBrief('Design a 5x5 deepslate house'), null);
  assert.equal(parseBrief('Design a cobble and deepslate house'), null);
  assert.equal(parseBrief('Design a netherite house'), null);
});

test('Forest House names select only the 15×9 lodge, preserving all timber choices and rotations', () => {
  const lodge = { type: 'design', style: 'lodge', width: 15, depth: 9, wood: 'spruce', turns: -1 };
  for (const name of ['Forest House', 'mansion', 'lodge', 'manor', 'woodland manor', 'forest lodge',
    'grand gabled hall', '15 by 9 house', 'woodland house', 'forest-house']) {
    assert.deepEqual(parseBrief('Design a ' + name)?.local, lodge, name);
  }
  for (const wood of Wood.options) {
    for (const turns of [-1, 0, 1, 2, 3]) {
      const text = 'Design a high-detail 15×9 Forest House in ' + wood + ' with turns ' + turns;
      assert.deepEqual(parseBrief(text)?.local, { ...lodge, wood, turns }, text);
    }
  }
  for (const instruction of ['7x7 mansion', '9x15 lodge', '5x9 forest house', '15x7 manor',
    '15x9 watchtower', '15x9 longhouse', '15x9 medieval house', '15x9 Victorian hall', '15x9 lodge facing east and west']) {
    assert.equal(parseBrief(instruction), null, instruction);
  }
  for (const style of Style.options) {
    for (const width of [5, 7, 11, 15]) {
      for (const depth of [5, 6, 7, 9]) {
        const valid = style === 'lodge' ? width === 15 && depth === 9
          : style === 'watchtower' ? width === 7 && depth === 7
            : width === 11 ? depth === 7 : width < 15 && depth < 9;
        assert.equal(Design.safeParse({ ...lodge, style, width, depth }).success, valid, [style, width, depth].join(' '));
      }
    }
  }
});

test('unconstrained model can offer a lodge, never a partial footprint or a different owner requirement', () => {
  const open: ReasoningInput = { task: 'architecture', context: '{}', memories: [] };
  const action = { type: 'design', style: 'lodge', width: 15, depth: 9, wood: 'spruce', turns: -1 };
  const schema = JSON.parse(JSON.stringify(prompt(open).format)).properties.action;
  assert.equal(schema.anyOf.length, 4);
  const variant = schema.anyOf.find((row: { properties: { style: { const?: string } } }) =>
    row.properties.style.const === 'lodge');
  assert.equal(variant.properties.width.const, 15);
  assert.equal(variant.properties.depth.const, 9);
  assert.deepEqual(parsePlan(open, { action }), action);
  for (const change of [{ depth: 5 }, { width: 7 }, { style: 'nordic' }, { turns: 4 }]) {
    assert.throws(() => parsePlan(open, { action: { ...action, ...change } }), /invalid_response/);
  }
  assert.throws(() => parsePlan({ ...open, fixed: { width: 7 } }, { action }), /invalid_response/);
  assert.throws(() => parsePlan({ ...open, task: 'dialogue' }, { action }), /invalid_response/);
  assert.throws(() => parsePlan({ ...open, task: 'command' }, { action }), /invalid_response/);
});
