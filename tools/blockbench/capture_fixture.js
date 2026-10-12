// Blockbench console / remote debugging, plugin loaded: prints fixtures/rig-blockbench.json for test_mineassault.mjs.
const here = '/home/rawhav0kk/projects/wf2-21/MineAssault/tools/blockbench';
const T = MineAssaultTools;
while (ModelProject.all.length) ModelProject.all[0].close(true);
await T.importPackModel(`${here}/fixtures/pack/assets/matest/models/bb/rig.glb`);
if (Dialog.open) Dialog.open.close(0);
const fs = T.fs(here);
const packRoot = `${here}/fixtures/pack`;
const {gltf, meshes, problems, channels} = await T.compileTagged(T.sourceOf(fs));
const textures = {};
for (const texture of T.usedTextures()) {
	const info = T.textureInfo(texture, packRoot, fs);
	textures[texture.name] = Object.assign(info, {file: info.file && info.file.slice(packRoot.length + 1)});
}
return JSON.stringify({gltf, meshes, textures, channels, problems});
