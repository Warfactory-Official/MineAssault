#!/usr/bin/env python3
"""Record the WFMedical/Corpse ragdoll bridge in a new, disposable filming world."""
import hashlib
import json
import shutil
import time
from pathlib import Path
from ma_mcp import tool
from warforge_stage import call, command
from warforge_grenades import ARCHIVE, wait_for


def main():
    port = 25583
    assert not call(port, 'get_status')['levelLoaded'], 'start from the title screen'
    stamp = time.strftime('%Y%m%d_%H%M%S')
    world = 'wf_showcase_ragdoll_' + stamp
    out = ARCHIVE / 'Notes' / ('ragdoll-proof-' + stamp)
    out.mkdir(parents=True, exist_ok=False)
    tool(port, 'create_stage_world', {'name': world})
    wait_for(port, lambda: call(port, 'get_status')['levelLoaded'])
    for text in ('forceload add -16 -16 16 16', 'gamerule doDaylightCycle false', 'time set noon',
                 'weather clear', 'fill -12 -61 -12 12 -61 12 smooth_stone'):
        command(port, text)
    viewer = next(p['name'] for p in call(port, 'stage_players') if not p['scripted'])
    command(port, f'gamemode spectator {viewer}')
    command(port, f'tp {viewer} -7 -53 -9 -35 35')
    for name, x in (('WF_RagDown', -3), ('WF_RagDead', 3)):
        command(port, f'player {name} spawn at {x}.5 -60 0.5 facing 0 0 in minecraft:overworld in survival')
        wait_for(port, lambda: any(p['name'].casefold() == name.casefold() for p in call(port, 'stage_players')))
        tool(port, 'stage_arm', {'player': name, 'gun': 'vics:akm', 'mags': 2})
        command(port, f'item replace entity {name} armor.head with minecraft:iron_helmet')
        command(port, f'item replace entity {name} armor.chest with minecraft:iron_chestplate')
    call(port, 'recording', {'action': 'start', 'label': 'ragdoll-medical-corpse-proof'})
    wait_for(port, lambda: call(port, 'recording').get('ready'))
    marks = {}
    checks = {}
    try:
        time.sleep(2)
        marks['downed'] = call(port, 'recording', {'action': 'mark', 'label': 'medical-downing'})
        # Forced KO prevents native wake rolls from ending the clinical setup before the corpse check.
        command(port, 'wfmedical unconscious WF_RagDown')
        time.sleep(4)
        checks['downed_pose'] = command(port, 'data get entity @e[type=wfmedical:ragdoll,limit=1] MedicalPose')
        tool(port, 'screenshot', {'file': str(out / 'live-medical.png')})
        marks['death'] = call(port, 'recording', {'action': 'mark', 'label': 'actual-death-corpse'})
        command(port, 'give WF_RagDead minecraft:diamond 7')
        command(port, 'damage WF_RagDead 100000 minecraft:generic_kill')
        time.sleep(4)
        checks['corpse'] = command(port, 'data get entity @e[type=corpse:corpse,limit=1] UUID')
        checks['dead_proxy'] = command(port, 'data get entity @e[type=wfmedical:ragdoll,nbt={MedicalCorpse:1b},limit=1] MedicalPose')
        tool(port, 'screenshot', {'file': str(out / 'live-corpses.png')})
        marks['recovery'] = call(port, 'recording', {'action': 'mark', 'label': 'medical-recovery'})
        command(port, 'wfmedical reset WF_RagDown')
        time.sleep(3)
        checks['live_proxy_removed'] = call(port, 'stage_command', {
            'command': 'execute if entity @e[type=wfmedical:ragdoll,nbt={MedicalCorpse:0b}]'})
        assert not checks['live_proxy_removed']['success'], 'medical proxy survived recovery'
    finally:
        call(port, 'recording', {'action': 'finish'})
        wait_for(port, lambda: not call(port, 'recording').get('saving'))
        recording = call(port, 'recording')
        (out / 'proof.json').write_text(json.dumps({'world': world, 'recording': recording,
            'markers': marks, 'checks': checks}, indent=2) + '\n')
        if recording.get('file'):
            game = Path.home() / '.local/share/PrismLauncher/instances/Warforge Harness Dev/minecraft'
            source = game / 'flashback/replays' / recording['file']
            if not source.exists():
                source = Path(recording['file'])
            assert source.is_file(), f'missing saved replay: {source}'
            dest = ARCHIVE / 'Flashback/Warforge Harness Dev' / source.name
            assert not dest.exists(), f'archive file exists: {dest}'
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(source, dest)
            assert hashlib.sha256(source.read_bytes()).digest() == hashlib.sha256(dest.read_bytes()).digest()
        print(json.dumps({'world': world, 'recording': recording, 'proof': str(out)}, indent=2))


if __name__ == '__main__':
    main()
