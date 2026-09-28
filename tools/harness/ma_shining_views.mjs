// Row 15 views: viewmodel FOV 110 (magazine in frame) for the coupled AK magazine per fed half, Obzor PiP (reticle +
// MW mask) at ADS, third person (arm slots unbound => no arm meshes). Args: <MineAssault> <converter out> [name]
// [k:v options.txt keys, e.g. renderDistance:2]; env VIEWS_ONLY=1: scope + third person only.
import fs from 'node:fs';
import path from 'node:path';
import { stageClosure } from '/home/rawhav0kk/projects/wf2-21/mc-harness/scenarios/ma_guns.mjs';
const HARNESS = '/home/rawhav0kk/projects/wf2-21/mc-harness';
const NS = 'mwshining:official/tcp.';

export default async function views(inst, [repo, packs, name = 'p15-view', ...opts]) {
  const options = Object.fromEntries(opts.map(o => o.split(/:(.*)/s).slice(0, 2)));
  const dst = path.join(HARNESS, 'instances', name, 'mineassault/packs');
  fs.rmSync(dst, { recursive: true, force: true });
  fs.mkdirSync(dst, { recursive: true });
  stageClosure(packs, ['mwshining.official'], dst);
  const cfg = path.join(HARNESS, 'instances', name, 'config');
  fs.mkdirSync(cfg, { recursive: true });
  fs.writeFileSync(path.join(cfg, 'mineassault-client.toml'), 'viewmodelFov = 110.0\nadsViewmodelFov = 55.0\n');
  await inst.startClient({ name, repo, options, world: { name: 'views', flat: true, gamemode: 'creative' } });
  const C = await inst.agent(name);
  const cmd = async command => {
    const r = await C.call('server.cmd', { command, as: name });
    if (!r.success) throw new Error(`${command}: ${JSON.stringify(r.output)}`);
    return r;
  };
  const wait = n => C.call('client.waitTicks', { n });
  const state = async () => JSON.stringify((await C.call('server.cmd', {
    command: 'data get entity @s SelectedItem.components."mineassault:gun_state"', as: name })).output);
  const shot = async step => console.log('SHOT', step,
    (await C.call('client.screenshot', { name: `${name}-${step}`, hideGui: false })).path);
  const bad = [];
  try {
    for (const c of ['time set noon', 'gamerule doDaylightCycle false', 'weather clear', 'kill @e[type=!player]',
      'tp @s 0.5 -60 0.5 0 0', 'fill -3 -60 12 3 -56 12 stone_bricks']) await cmd(c);
    await C.call('server.cmd', { command: 'clear @s', as: name });
    await C.call('client.look', { yaw: 0, pitch: 2, pin: true });
    await cmd(`item replace entity @s hotbar.0 with ${NS}ak74`);
    await cmd(`item replace entity @s hotbar.1 with ${NS}akfastammo[mineassault:mag_contents={runs:[{round:"${NS}7_62",count:60}]}]`);
    await cmd(`item replace entity @s hotbar.2 with ${NS}scope_obzor`);
    await C.call('client.hotbar', { slot: 0 });
    await wait(60);
    const only = process.env.VIEWS_ONLY;
    if (!only) {
    await C.call('client.press', { key: 'key.mineassault.reload' });
    await wait(120);
    await shot('dual-half0');
    await C.call('client.hold', { keys: ['attack'], ticks: 0 });
    await wait(110);
    await C.call('client.release', { keys: ['attack'] });
    await wait(20);
    await shot('dual-half0-dry');
    await C.call('client.press', { key: 'key.mineassault.reload' });
    await wait(80);
    const st = await state();
    if (/reserve/.test(st)) bad.push(`not flipped: ${st}`);
    await shot('dual-half1');
    }
    const fit = await C.call('server.cmd', { command: `mineassault tune ${name} fit "sight" 2 0`, as: name });
    console.log('FIT', JSON.stringify(fit.output));
    await wait(20);
    await C.call('client.hold', { keys: ['use'], ticks: 0 });
    await wait(40);
    await shot('obzor-ads');
    const PS = 'com.wf.mineassault.client.view.PipScope';
    const pe = (await C.call('client.eval', { paths: [PS + '#lensTan', PS + '#magnification', PS + '#LENS_PX', PS + '#HOLE',
      PS + '#rendered', PS + '#lensValid', PS + '#crop', PS + '#SHAKE'], ticks: 1 })).samples[0];
    console.log('PIP', JSON.stringify(pe));
    if (pe[PS + '#rendered'] !== true) bad.push('PiP picture not rendered: ' + JSON.stringify(pe));
    await C.call('client.release', { keys: ['use'] });
    await wait(20);
    await shot('obzor-hip');
    await C.call('client.press', { key: 'key.togglePerspective' });
    await wait(20);
    await shot('third-back');
    await C.call('client.press', { key: 'key.togglePerspective' });
    await wait(20);
    await shot('third-front');
    if (bad.length) throw new Error(bad.join('; '));
    console.log('VIEWS OK');
  } finally {
    await inst.stop(name);
  }
}
