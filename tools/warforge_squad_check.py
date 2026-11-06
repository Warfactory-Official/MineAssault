#!/usr/bin/env python3
"""Native squad/medical rehearsal in a NEW disposable world. Keeps actual item costs and revive odds.

Requires Warforge Harness Dev's title screen. Trace files go to the footage archive.
Clinical injuries use WFMedical debug commands for setup; care and CPR use normal gameplay actions.
"""
import argparse
import json
import math
import sys
import time
from pathlib import Path

from ma_mcp import tool
from warforge_stage import call, checked_players, command
from warforge_grenades import ARCHIVE, wait_for

NAMES = ['WF_A1', 'WF_A2', 'WF_A3', 'WF_A4', 'WF_D1']
Y = -60


def fill(port, text):
    result = call(port, 'stage_command', {'command': text})
    if not result['success'] and result['messages'] not in (
            ['No blocks were filled'], ['No chunks were marked for force loading']):
        raise RuntimeError(f'{text}: {result["messages"]}')


def setup(port):
    status = call(port, 'get_status')
    if status['levelLoaded']:
        raise RuntimeError('start from the title screen; the check never clears an existing world')
    world = 'wf_showcase_squad_' + time.strftime('%Y%m%d_%H%M%S')
    tool(port, 'create_stage_world', {'name': world})
    wait_for(port, lambda: call(port, 'get_status')['levelLoaded'])
    for text in ('forceload add -24 -18 24 18', 'gamerule doDaylightCycle false',
                 'gamerule doWeatherCycle false', 'time set noon', 'weather clear',
                 'fill -24 -61 -18 24 -61 18 smooth_stone', 'fill -24 -60 -18 24 -54 18 air'):
        fill(port, text)
    viewer = next(p['name'] for p in call(port, 'stage_players') if not p['scripted'])
    command(port, f'gamemode spectator {viewer}')
    command(port, f'tp {viewer} -16 -43 -16 -45 35')
    for i, name in enumerate(NAMES):
        command(port, f'player {name} spawn at {-18 + i * 3}.5 -60 12.5 facing -90 0 in minecraft:overworld in survival')
    wait_for(port, lambda: set(n.casefold() for n in NAMES) <=
             {p['name'].casefold() for p in call(port, 'stage_players')})
    checked_players(port, [{'name': n} for n in NAMES])
    return world


def reset(port):
    tool(port, 'stage_bots', {'clear': True})
    for name in NAMES:
        command(port, f'wfmedical reset {name}')
        call(port, 'stage_command', {'command': f'gamemode survival {name}'})
        command(port, f'tp {name} -20.5 -60 16.5 -90 0')
    for entity in ('wflib:thrown_charge', 'wflib:mist'):
        call(port, 'stage_command', {'command': f'kill @e[type={entity}]'})
    fill(port, 'fill -24 -60 -18 24 -54 18 air')


def actor(port, name, pos, role='rifle', team='A', fire='off', mode='post', yaw=-90, **extra):
    command(port, f'tp {name} {pos[0]} {pos[1]} {pos[2]} {yaw} 0')
    result = call(port, 'stage_bot', {'name': name, 'team': team, 'squad': team, 'role': role,
                'mode': mode, 'anchor': pos, 'gun': 'vics:pkm' if role == 'mg' else 'vics:akm',
                'arm': True, 'fire': fire, 'sprint': True, 'crouch': False, 'spread': 2,
                'burst': 6 if role == 'mg' else 3, 'pause': 14, **extra})
    wait_for(port, lambda: any(b['name'].casefold() == name.casefold()
             and b.get('medical_items', {}).get('wfmedical:bandage', 0) >= (4 if role == 'medic' else 1)
             for b in call(port, 'stage_bots')))
    return result


def sample(port, seconds, stop=None):
    samples = []
    until = time.monotonic() + seconds
    while time.monotonic() < until:
        frame = {b['name'].casefold(): b for b in call(port, 'stage_bots')}
        samples.append(frame)
        if stop and stop(frame):
            break
        time.sleep(.15)
    return samples


def check_medical(cases):
    arms = [f['wf_a1'] for f in cases['arms-mobile']]
    if not any(b['medical_hands'] and not b['medical_downed'] for b in arms):
        raise RuntimeError('arm-injury setup did not produce a mobile hands-disabled soldier')
    if max(math.dist(b['position'], arms[0]['position']) for b in arms) < 1:
        raise RuntimeError('hands-disabled soldier did not remain mobile')
    care = [f['wf_a1'] for f in cases['self-care']]
    if max(b['treatments'] for b in care) < 2 or care[-1]['bleeding'] > .01 or care[-1]['blood_fraction'] < .95:
        raise RuntimeError('self treatment did not consume supplies, control bleeding and replace blood')
    buddy = cases['buddy-revive']
    if not any(f['wf_a1']['medical_downed'] and f['wf_a1'].get('effective_posture') in ('prone', 'downed') for f in buddy):
        raise RuntimeError('incapacitated soldier never adopted a downed/prone posture')
    if max(f['wf_a2']['revives'] for f in buddy) < 1:
        raise RuntimeError('no successful native teammate resuscitation in this take; inspect attempts/medical condition')
    if not any(f['wf_a4']['shots'] > 0 and f['wf_a2']['state'] in ('reviving', 'treating-ally') for f in buddy):
        raise RuntimeError('squad support gun did not cover the treatment')
    if buddy[-1]['wf_a1']['medical_downed']:
        raise RuntimeError('casualty did not remain awake after care')
    return {'mobile_arms_wounded': True, 'self_items_used': max(b['treatments'] for b in care),
            'revives': max(f['wf_a2']['revives'] for f in buddy),
            'revive_attempts': max(f['wf_a2']['revive_attempts'] for f in buddy),
            'covering_rounds': max(f['wf_a4']['shots'] for f in buddy)}


def record_medical(port, world, out):
    if out.exists():
        raise ValueError(f'output already exists: {out}')
    cases = {}
    reset(port)
    call(port, 'recording', {'action': 'start', 'label': 'squad-medical-check'})
    wait_for(port, lambda: call(port, 'recording').get('ready'))
    try:
        for limb in ('LEFT_ARM', 'RIGHT_ARM'):
            for _ in range(2):
                command(port, f'wfmedical trauma add WF_A1 {limb} fracture 1')
        actor(port, 'WF_A1', [-6.5, Y, .5], sprint=False, path=[[3.5, Y, .5]])
        call(port, 'recording', {'action': 'mark', 'label': 'arms-mobile'})
        cases['arms-mobile'] = sample(port, 2.5)

        reset(port)
        actor(port, 'WF_A1', [-2.5, Y, .5])
        command(port, 'wfmedical trauma add WF_A1 LEFT_ARM puncture 0.5')
        command(port, 'wfmedical blood set WF_A1 4100')
        call(port, 'recording', {'action': 'mark', 'label': 'self-care'})
        cases['self-care'] = sample(port, 13, lambda f: f['wf_a1']['treatments'] >= 2
                                   and f['wf_a1']['blood_fraction'] > .95 and f['wf_a1']['bleeding'] <= .01)

        reset(port)
        actor(port, 'WF_A1', [-2.5, Y, .5])
        actor(port, 'WF_A2', [-10.5, Y, .5], role='medic')
        actor(port, 'WF_A4', [-6.5, Y, 5.5], role='mg', fire='burst')
        actor(port, 'WF_D1', [16.5, Y, .5], team='D', yaw=90)
        command(port, 'gamemode creative WF_D1')  # a non-firing, invulnerable target for the covering gun
        command(port, 'clear WF_A2 wfmedical:blood_bag')
        command(port, 'wfmedical trauma add WF_A1 LEFT_ARM laceration_small 0.4')
        command(port, 'wfmedical blood set WF_A1 3400')
        call(port, 'recording', {'action': 'mark', 'label': 'buddy-revive'})
        cases['buddy-revive'] = sample(port, 60, lambda f: f['wf_a2']['revives'] > 0
                                      and not f['wf_a1']['medical_downed'] and f['wf_a1']['blood_fraction'] > .85)
    finally:
        tool(port, 'stage_bots', {'clear': True})
        call(port, 'recording', {'action': 'finish'})
        wait_for(port, lambda: call(port, 'recording').get('file') and not call(port, 'recording').get('saving'))
        replay = call(port, 'recording')['file']
        out.parent.mkdir(parents=True, exist_ok=True)
        with out.open('x') as f:
            json.dump({'world': world, 'replay': replay, 'cases': cases}, f, indent=2)
    return {'replay': replay, 'trace': str(out), 'checks': check_medical(cases)}


def check_field(cases):
    if any(f['wf_a1']['threats'] or f['wf_a1']['target'] for f in cases['rear-silent']):
        raise RuntimeError('silent rear contact was detected outside the field of view')
    heard = cases['rear-gunfire']
    if not any(f['wf_a1']['heard_shots'] for f in heard) or not any(f['wf_a1']['target'] for f in heard):
        raise RuntimeError('rear gunfire did not cause a turn and visual acquisition')
    if not any(f['wf_a2']['reports'] for f in cases['shared-contact']):
        raise RuntimeError('observer did not report the contact to its squad')
    smoke = cases['smoke-screen']
    if not any(f['wf_a1']['target'] for f in cases['before-smoke']) or any(f['wf_a1']['target'] for f in smoke):
        raise RuntimeError('smoke did not hide a previously visible contact')
    if any(f['wf_a1']['grenade_escapes'] for f in smoke):
        raise RuntimeError('friendly smoke triggered a fragmentation escape')
    route = cases['doorway']
    for name, goal in (('wf_a1', [8.5, Y, .5]), ('wf_a2', [-8.5, Y, .5])):
        if math.dist(route[-1][name]['position'], goal) > 2:
            raise RuntimeError(f'{name} did not clear the doorway')
        if any(abs(f[name]['position'][1] - Y) > .25 for f in route):
            raise RuntimeError('flat doorway caused unnecessary jumping')
    return {'rear_silent_undetected': True, 'gunfire_acquired': True, 'contact_shared': True,
            'smoke_occludes': True, 'friendly_smoke_safe': True, 'doorway_cleared': True}


def record_field(port, world, out):
    if out.exists():
        raise ValueError(f'output already exists: {out}')
    cases = {}
    reset(port)
    call(port, 'recording', {'action': 'start', 'label': 'squad-field-check'})
    wait_for(port, lambda: call(port, 'recording').get('ready'))
    try:
        actor(port, 'WF_A1', [.5, Y, .5], yaw=90)
        actor(port, 'WF_D1', [16.5, Y, .5], team='D', yaw=90)
        for name in ('WF_A1', 'WF_D1'):
            command(port, f'gamemode creative {name}')
        call(port, 'recording', {'action': 'mark', 'label': 'rear-silent'})
        cases['rear-silent'] = sample(port, 2)
        call(port, 'stage_bot', {'name': 'WF_D1', 'fire': 'burst'})
        call(port, 'recording', {'action': 'mark', 'label': 'rear-gunfire'})
        cases['rear-gunfire'] = sample(port, 4)

        reset(port)
        actor(port, 'WF_A1', [.5, Y, .5])
        actor(port, 'WF_A2', [.5, Y, 6.5], yaw=90)
        actor(port, 'WF_D1', [16.5, Y, .5], team='D', yaw=90)
        call(port, 'recording', {'action': 'mark', 'label': 'shared-contact'})
        cases['shared-contact'] = sample(port, 3)

        reset(port)
        actor(port, 'WF_A1', [.5, Y, .5])
        actor(port, 'WF_A2', [-6.5, Y, .5], grenades=['ma_grenades:m18_white'])
        actor(port, 'WF_D1', [16.5, Y, .5], team='D', yaw=90)
        cases['before-smoke'] = sample(port, 1)
        call(port, 'stage_bot', {'name': 'WF_A2', 'throw': 'ma_grenades:m18_white', 'at': [8.5, Y, .5]})
        call(port, 'recording', {'action': 'mark', 'label': 'smoke-deploy'})
        cases['smoke-deploy'] = sample(port, 9)
        call(port, 'recording', {'action': 'mark', 'label': 'smoke-screen'})
        cases['smoke-screen'] = sample(port, 3)

        reset(port)
        fill(port, 'fill 0 -60 -8 0 -57 8 stone_bricks')
        fill(port, 'fill 0 -60 0 0 -58 0 air')
        actor(port, 'WF_A1', [-8.5, Y, .5], mode='advance', anchor=[8.5, Y, .5], path=[[8.5, Y, .5]])
        actor(port, 'WF_A2', [8.5, Y, .5], yaw=90, mode='advance', anchor=[-8.5, Y, .5], path=[[-8.5, Y, .5]])
        call(port, 'recording', {'action': 'mark', 'label': 'doorway'})
        cases['doorway'] = sample(port, 15, lambda f: math.dist(f['wf_a1']['position'], [8.5, Y, .5]) < 1
                                  and math.dist(f['wf_a2']['position'], [-8.5, Y, .5]) < 1)
    finally:
        tool(port, 'stage_bots', {'clear': True})
        call(port, 'recording', {'action': 'finish'})
        wait_for(port, lambda: call(port, 'recording').get('file') and not call(port, 'recording').get('saving'))
        replay = call(port, 'recording')['file']
        with out.open('x') as f:
            json.dump({'world': world, 'replay': replay, 'cases': cases}, f, indent=2)
    return {'replay': replay, 'trace': str(out), 'checks': check_field(cases)}


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--port', type=int, default=25583)
    parser.add_argument('--kind', choices=('medical', 'field'), default='medical')
    parser.add_argument('--out', type=Path)
    args = parser.parse_args()
    args.out = args.out or ARCHIVE / ('Warforge Showcase - squad ' + args.kind + ' ' + time.strftime('%Y%m%d-%H%M%S') + '.json')
    try:
        if not Path('/run/media/overlord/External').is_mount():
            raise RuntimeError('external footage drive is not mounted')
        if args.out.exists():
            raise ValueError('choose an unused trace filename')
        record = record_medical if args.kind == 'medical' else record_field
        print(json.dumps(record(args.port, setup(args.port), args.out), indent=2))
    except (ValueError, RuntimeError, TimeoutError, OSError) as error:
        sys.exit(str(error))
