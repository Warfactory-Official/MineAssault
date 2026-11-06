#!/usr/bin/env python3
"""Record visible/audible grenade escapes and a blind, silent control in a NEW filming world.

Uses two Carpet actors, real M67 throws, and the existing bots. The silent control
starts perception after a real charge settles, then removes it before detonation.
Requires the title screen. Output goes to the footage archive; never overwrites.
"""
import argparse
import json
import math
import sys
import time
from pathlib import Path

from warforge_stage import call, checked_players, command
from ma_mcp import tool

ARCHIVE = Path('/run/media/overlord/External/The Beginning/Rommie Gear Video Folder/Warforge Archive')
BOT, THROWER = 'WF_Evader', 'WF_Thrower'
START, GOAL = [0.5, -60, 0.5], [8.5, -60, 0.5]


def check(samples, expect_escape):
    escaping = [s for s in samples if s['state'] == 'grenade-escape']
    distance = max(math.dist(s['position'], START) for s in samples)
    if expect_escape:
        if not escaping or distance < 5:
            raise RuntimeError(f'no meaningful escape: states={sorted({s["state"] for s in samples})}, distance={distance:.2f}')
        resumed = [s for s in samples if s['grenade_escapes'] and not s['known_grenades'] and s['state'] == 'move']
        if not resumed:
            raise RuntimeError('bot did not resume its scripted path after the grenade')
    elif any(s['known_grenades'] or s['grenade_escapes'] for s in samples):
        raise RuntimeError('bot detected an unseen, silent grenade')
    return {'escaped': bool(escaping), 'max_displacement': distance,
            'senses': sorted({n['sense'] for s in samples for n in s['grenade_danger']})}


def wait_for(port, predicate, timeout=120):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        if predicate():
            return
        time.sleep(.2)
    raise TimeoutError('filming client did not reach the requested state')


def run(port, instance, out):
    if out.exists():
        raise ValueError(f'output already exists: {out}')
    if not Path('/run/media/overlord/External').is_mount():
        raise RuntimeError('external footage drive is not mounted')
    state = call(port, 'get_status')
    if state['levelLoaded'] or state['screen'] != 'WFTitleScreen':
        raise RuntimeError('start this check from the title screen; existing worlds are left alone')
    world = 'wf_showcase_grenades_' + time.strftime('%Y%m%d_%H%M%S')
    tool(port, 'create_stage_world', {'name': world})
    wait_for(port, lambda: call(port, 'get_status')['levelLoaded'])
    return record_check(port, instance, out, world)


def record_check(port, instance, out, world):
    if out.exists():
        raise ValueError(f'output already exists: {out}')
    for text in ('forceload add -24 -18 24 18', 'gamerule doDaylightCycle false',
                 'gamerule doWeatherCycle false', 'time set noon', 'weather clear',
                 'fill -24 -61 -18 24 -61 18 smooth_stone', 'fill -24 -60 -18 24 -54 18 air'):
        result = call(port, 'stage_command', {'command': text})
        if not result['success'] and result['messages'] not in (
                ['No blocks were filled'], ['No chunks were marked for force loading']):
            raise RuntimeError(f'{text}: {result["messages"]}')
    viewer = next(p['name'] for p in call(port, 'stage_players') if not p['scripted'])
    command(port, f'gamemode spectator {viewer}')
    command(port, f'tp {viewer} -16 -43 -16 -45 35')
    online = {p['name'].casefold() for p in call(port, 'stage_players')}
    for name, x in ((BOT, .5), (THROWER, 4.5)):
        if name.casefold() not in online:
            command(port, f'player {name} spawn at {x} -60 0.5 facing -90 0 in minecraft:overworld in survival')
    wait_for(port, lambda: {BOT.casefold(), THROWER.casefold()} <=
             {p['name'].casefold() for p in call(port, 'stage_players')})
    checked_players(port, [{'name': BOT}, {'name': THROWER}])
    results = {}
    started = False
    try:
        call(port, 'recording', {'action': 'start', 'label': 'grenade-awareness-check'})
        started = True
        wait_for(port, lambda: call(port, 'recording').get('ready'))
        for label, yaw, duration, wall in (('seen-wall-escape', -90, 8, True),
                                            ('heard-behind', 90, 8, False),
                                            ('unseen-silent', 90, 2, False)):
            tool(port, 'stage_bots', {'clear': True})
            call(port, 'stage_command', {'command': 'kill @e[type=wflib:thrown_charge]'})
            call(port, 'stage_command', {'command': 'wfmedical reset ' + BOT})
            call(port, 'stage_command', {'command': 'fill -2 -60 -3 -2 -58 3 ' + ('stone_bricks' if wall else 'air')})
            command(port, f'tp {BOT} 0.5 -60 0.5 {yaw} 0')
            command(port, f'tp {THROWER} 4.5 -60 0.5 90 90')
            silent = label == 'unseen-silent'
            if silent:
                command(port, 'fill 4 -60 -4 4 -57 4 stone_bricks')
                command(port, f'tp {THROWER} 8.5 -60 0.5 90 90')
                command(port, f'item replace entity {THROWER} weapon.mainhand with ma_grenades:m67')
                command(port, f'mineassault grenade {THROWER} PULL_PIN_COCKED')
                command(port, f'mineassault grenade {THROWER} THROW')
                time.sleep(1)  # hearing starts after the landing sound; the charge is behind the actor
            call(port, 'stage_bot', {'name': BOT, 'team': 'A', 'mode': 'post', 'anchor': START,
                                   'sprint': False, 'crouch': False, 'fire': 'off',
                                   'gun': 'vics:akm', 'arm': True})
            call(port, 'recording', {'action': 'mark', 'label': label})
            if not silent:
                command(port, f'item replace entity {THROWER} weapon.mainhand with ma_grenades:m67')
                command(port, f'mineassault grenade {THROWER} PULL_PIN_COCKED')
                command(port, f'mineassault grenade {THROWER} THROW')
                # Queue a conflicting order: escape must interrupt it, then resume it.
                goal = GOAL if wall else [-8.5, -60, .5]
                call(port, 'stage_bot', {'name': BOT, 'path': [goal]})
            command(port, f'tp {THROWER} 22.5 -60 16.5')
            samples = []
            end = time.monotonic() + duration
            while time.monotonic() < end:
                samples.append(next(s for s in call(port, 'stage_bots') if s['name'] == BOT))
                time.sleep(.1)
            results[label] = {'samples': samples}
            print(label, 'sampled', len(samples), 'frames', flush=True)
    finally:
        tool(port, 'stage_bots', {'clear': True})
        call(port, 'stage_command', {'command': 'kill @e[type=wflib:thrown_charge]'})
        if started:
            call(port, 'recording', {'action': 'finish'})
            wait_for(port, lambda: call(port, 'recording').get('file') and not call(port, 'recording').get('saving'))
            saved = call(port, 'recording')['file']
            out.parent.mkdir(parents=True, exist_ok=True)
            with out.open('x') as f:
                json.dump({'instance': instance, 'world': world, 'replay': saved, 'cases': results}, f, indent=2)
    for label, result in results.items():
        result['check'] = check(result['samples'], label != 'unseen-silent')
    if results['heard-behind']['check']['senses'] != ['heard']:
        raise RuntimeError('behind-the-back check did not isolate hearing; inspect trace')
    return {'replay': saved, 'trace': str(out),
            'checks': {label: r['check'] for label, r in results.items()}}


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--port', type=int, default=25583)
    parser.add_argument('--instance', default='Warforge Harness Dev')
    parser.add_argument('--out', type=Path, default=ARCHIVE / ('Warforge Showcase - grenade awareness ' + time.strftime('%Y%m%d-%H%M%S') + '.json'))
    args = parser.parse_args()
    try:
        print(json.dumps(run(args.port, args.instance, args.out), indent=2))
    except (RuntimeError, ValueError, OSError, TimeoutError) as error:
        sys.exit(str(error))
