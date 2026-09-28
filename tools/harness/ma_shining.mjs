// MineAssault row 15: MW Shining AK-74 (tcp.ak74) in first person with the player's skin on the MW arm meshes:
// draw, load, fire, tactical + empty reload, unload, inspect, mode change (m4a4), coupled magazine flip (reloadQuick),
// takedown (glock40), ADS. Screenshots per step; SAMPLE action + arm skin + shake + FX counters logged; throws on a
// failed check. Args: <MineAssault worktree> <converter out (…/mineassault)> [name] [steps=all]
import fs from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import { stageClosure } from '/home/rawhav0kk/projects/wf2-21/mc-harness/scenarios/ma_guns.mjs';
const HARNESS = '/home/rawhav0kk/projects/wf2-21/mc-harness';
const VR = 'com.wf.mineassault.client.view.ViewmodelRenderer';
const LG = 'com.wf.mineassault.client.LocalGun';
const MF = 'com.wf.mineassault.client.fx.MuzzleFx';
const NS = 'mwshining:official/tcp.';
const AK = NS + 'ak74', AKMAG = NS + 'akammo', DUAL = NS + 'akfastammo', R762 = NS + '7_62';
const GLOCK = NS + 'glock40', GMAG = NS + 'glock40ammo', R9 = NS + '9';
const M4 = NS + 'm4a4', M4MAG = NS + 'm4a4ammo', R556 = NS + '5_56';

export default async function shining(inst, [repo, packs, name = 'p15-shw', steps = 'all']) {
  const want = s => steps === 'all' || steps.split(',').includes(s);
  const dst = path.join(HARNESS, 'instances', name, 'mineassault/packs');
  fs.rmSync(dst, { recursive: true, force: true });
  fs.mkdirSync(dst, { recursive: true });
  console.log('STAGED', stageClosure(packs, ['mwshining.official'], dst).join(' '));
  await inst.startClient({ name, repo, world: { name: 'shining', flat: true, gamemode: 'creative' } });
  const C = await inst.agent(name);
  const cmd = async command => {
    const r = await C.call('server.cmd', { command, as: name });
    if (!r.success) throw new Error(`${command}: ${JSON.stringify(r.output)}`);
    return r;
  };
  const wait = n => C.call('client.waitTicks', { n });
  const ev = async paths => (await C.call('client.eval', { paths, ticks: 1 })).samples[0];
  const P = {
    action: `${VR}#SAMPLE.action`, clip: `${VR}#SAMPLE.clip`, time: `${VR}#SAMPLE.time`,
    skin: `${VR}#ARM_SKIN.skin`, slim: `${VR}#ARM_SKIN.slim`, shakeFrame: `${VR}#shakeFrame`, frame: `${VR}#frame`,
    shake: `${VR}#SHAKE`, holstered: `${LG}#holstered`, muzzle: `${VR}#muzzleValid`,
    casings: `${MF}#casings`, smokes: `${MF}#ejectSmokes`, flashes: `${MF}#flashes`,
  };
  const sample = async () => {
    const e = await ev(Object.values(P));
    return Object.fromEntries(Object.entries(P).map(([k, p]) => [k, e[p]]));
  };
  const state = async () => JSON.stringify((await C.call('server.cmd', {
    command: 'data get entity @s SelectedItem.components."mineassault:gun_state"', as: name })).output);
  const shot = async step => {
    const s = await sample();
    const r = await C.call('client.screenshot', { name: `${name}-${step}`, hideGui: false });
    console.log('SHOT', step, r.path, JSON.stringify(s));
    s.path = r.path;
    return s;
  };
  const bad = [];
  const expect = (ok, msg) => { if (!ok) { bad.push(msg); console.log('BAD', msg); } };
  const press = key => C.call('client.press', { key: `key.mineassault.${key}` });
  const fireFor = async ticks => {
    await C.call('client.hold', { keys: ['attack'], ticks: 0 });
    await wait(ticks);
    await C.call('client.release', { keys: ['attack'] });
  };
  try {
    for (const c of ['time set noon', 'gamerule doDaylightCycle false', 'weather clear', 'kill @e[type=!player]',
      'tp @s 0.5 -60 0.5 0 0', 'fill -3 -60 8 3 -57 8 stone_bricks']) await cmd(c);
    await C.call('server.cmd', { command: 'clear @s', as: name });
    await C.call('client.look', { yaw: 0, pitch: 2, pin: true });
    await cmd(`item replace entity @s hotbar.0 with ${AK}`);
    await cmd(`item replace entity @s hotbar.1 with ${AKMAG}[mineassault:mag_contents={runs:[{round:"${R762}",count:30}]}]`);
    await cmd(`item replace entity @s hotbar.2 with ${AKMAG}[mineassault:mag_contents={runs:[{round:"${R762}",count:30}]}]`);
    await cmd(`item replace entity @s inventory.0 with ${AKMAG}[mineassault:mag_contents={runs:[{round:"${R762}",count:30}]}]`);
    await C.call('client.hotbar', { slot: 0 });
    await wait(12);
    let s = await shot('ak-draw-mid');
    expect(s.action === 'DRAW', `draw action ${s.action}`);
    expect(s.skin && String(s.skin).includes('textures/entity/player'), `arm skin not bound: ${s.skin}`);
    expect(s.shakeFrame >= s.frame - 2, `camera shake not set (${s.shakeFrame} vs ${s.frame})`);
    await wait(40);
    s = await shot('ak-idle-empty');
    if (want('load')) {
      await press('reload');
      await wait(8);
      s = await shot('ak-load-mid');
      expect(s.action === 'LOAD_START', `load action ${s.action}`);
      await wait(100);
      const st = await state();
      expect(/mag/.test(st), `no mag after load: ${st}`);
      const ld = await shot('ak-loaded');
      try {
        console.log(execFileSync('python3', [path.join(path.dirname(new URL(import.meta.url).pathname), 'check_arms.py'), ld.path, '20000']).toString().trim());
      } catch (e) {
        expect(false, 'arms not drawn with the skin: ' + e.stdout);
      }
    }
    const perf = async tag => {
      const PERF = [`${VR}#handNanos`, `${VR}#partsNanos`, `${VR}#handFrames`];
      const a = await ev(PERF);
      await wait(200);
      const b = await ev(PERF);
      const f = b[PERF[2]] - a[PERF[2]];
      console.log('PERF', tag, 'hand pass', ((b[PERF[0]] - a[PERF[0]]) / 1000 / f).toFixed(1), 'us/frame, row-15 parts',
        ((b[PERF[1]] - a[PERF[1]]) / 1000 / f).toFixed(2), 'us/frame over', f, 'frames');
    };
    if (want('perf')) await perf('akammo');
    if (want('fire')) {
      const before = await sample();
      await C.call('client.hold', { keys: ['attack'], ticks: 0 });
      await wait(3);
      s = await shot('ak-fire');
      await wait(5);
      await C.call('client.release', { keys: ['attack'] });
      await wait(15);
      const after = await sample();
      expect(String(s.action).startsWith('FIRE'), `fire action ${s.action}`);
      expect(s.muzzle === true, 'socket_muzzle unused');
      expect(after.casings > before.casings, `no case ejected (${before.casings} -> ${after.casings})`);
      expect(after.smokes > before.smokes, `ejectSmoke puff missing (${before.smokes} -> ${after.smokes})`);
      await shot('ak-after-fire');
    }
    if (want('tactical')) {
      await press('reload');
      await wait(8);
      s = await shot('ak-reload-tactical');
      expect(s.action === 'RELOAD_TACTICAL', `tactical action ${s.action}`);
      await wait(100);
    }
    if (want('empty')) {
      await fireFor(110);
      await wait(20);
      const st = await state();
      expect(!/chamber/.test(st), `still chambered after emptying: ${st}`);
      await shot('ak-empty-idle');
      await press('reload');
      await wait(8);
      s = await shot('ak-reload-empty');
      expect(s.action === 'RELOAD_TACTICAL', `empty reload (reloadTactical clip fallback) action ${s.action}`);
      await wait(100);
    }
    if (want('unload')) {
      await press('unload');
      await wait(1);
      s = await shot('ak-unload');
      console.log('UNLOAD action (clip 2.2 ticks)', s.action);
      await wait(40);
      const st = await state();
      expect(!/"mag"|mag:/.test(st), `mag still seated after unload: ${st}`);
    }
    if (want('inspect')) {
      await press('inspect');
      await wait(2);
      s = await shot('ak-inspect');
      expect(s.action === 'INSPECT' || s.action === 'INSPECT_EMPTY', `inspect action ${s.action}`);
      await wait(30);
    }
    if (want('mode')) {
      const st = await state();
      await press('fire_mode');
      await wait(5);
      s = await sample();
      expect(s.action !== 'MODE_SWITCH', `single-mode AK switched mode (${s.action})`);
      expect((await state()) === st, 'single-mode AK state changed');
    }
    if (want('quick')) {
      await cmd(`item replace entity @s hotbar.3 with ${DUAL}[mineassault:mag_contents={runs:[{round:"${R762}",count:60}]}]`);
      await press('reload');
      await wait(120);
      let st = await state();
      console.log('DUAL SEATED', st);
      expect(/reserve: 30/.test(st), `dual mag not seated with reserve 30: ${st}`);
      await shot('ak-dual-half0');
      if (want('perf')) await perf('akfastammo');
      await fireFor(110);
      await wait(20);
      st = await state();
      console.log('DUAL DRY', st);
      await press('reload');
      await wait(10);
      s = await shot('ak-reload-quick');
      expect(s.action === 'RELOAD_TACTICAL', `quick reload (fallback clip) action ${s.action}`);
      await wait(60);
      st = await state();
      console.log('DUAL FLIPPED', st);
      expect(!/reserve/.test(st) && /chamber/.test(st), `not flipped: ${st}`);
      await shot('ak-dual-half1');
    }
    if (want('ads')) {
      await C.call('client.hold', { keys: ['use'], ticks: 0 });
      await wait(25);
      await shot('ak-ads');
      await C.call('client.release', { keys: ['use'] });
      await wait(10);
    }
    if (want('takedown')) {
      await cmd(`item replace entity @s hotbar.5 with ${GLOCK}`);
      await cmd(`item replace entity @s hotbar.6 with ${GMAG}[mineassault:mag_contents={runs:[{round:"${R9}",count:15}]}]`);
      await C.call('client.hotbar', { slot: 5 });
      await wait(60);
      await press('reload');
      await wait(120);
      await shot('glock-idle');
      await C.call('client.hotbar', { slot: 0 });
      await wait(12);
      s = await shot('glock-takedown');
      expect(s.holstered != null && s.action === 'TAKEDOWN', `takedown: holstered ${s.holstered} action ${s.action}`);
      await wait(60);
      s = await sample();
      expect(s.holstered == null, 'still holstering after the clip');
      await shot('ak-after-takedown');
    }
    if (want('m4')) {
      await cmd(`item replace entity @s hotbar.7 with ${M4}`);
      await cmd(`item replace entity @s hotbar.8 with ${M4MAG}[mineassault:mag_contents={runs:[{round:"${R556}",count:30}]}]`);
      await C.call('client.hotbar', { slot: 7 });
      await wait(40);
      await press('fire_mode');
      await wait(1);
      s = await shot('m4-mode');
      expect(s.action === 'MODE_SWITCH', `m4 mode switch action ${s.action}`);
      await wait(20);
    }
    if (bad.length) throw new Error('shining checks: ' + bad.join('; '));
    console.log('SHINING OK');
  } finally {
    await inst.stop(name);
  }
}
