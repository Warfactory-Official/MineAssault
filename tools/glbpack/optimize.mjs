// node optimize.mjs <outDir> <srcDir>=<outPrefix>...
// Every *.glb under srcDir -> gltfpack (meshopt) -> <outDir>/<outPrefix>/<relative path>, structure-checked.
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { availableParallelism } from 'node:os';
import { createRequire } from 'node:module';
import fs from 'node:fs/promises';
import path from 'node:path';
import { chunks, assemble, lossy, restoreExtras, verify } from './glb.mjs';

const run = promisify(execFile);
const cli = createRequire(import.meta.url).resolve('gltfpack/cli.js');
const FLAGS = ['-cc', '-tr', '-vpf', '-vp', '16', '-vtf', '-vt', '16', '-vn', '12', '-af', '0', '-at', '24', '-ar', '16', '-as', '24', '-ac', '-kn', '-km', '-ke', '-kv'];

const [outDir, ...pairs] = process.argv.slice(2);
const jobs = [];
async function walk(dir, rel, prefix) {
  for (const e of await fs.readdir(path.join(dir, rel), { withFileTypes: true })) {
    const r = path.join(rel, e.name);
    if (e.isDirectory()) await walk(dir, r, prefix);
    else if (e.name.endsWith('.glb')) jobs.push({ src: path.join(dir, r), dst: path.join(outDir, prefix, r) });
  }
}
for (const p of pairs) {
  const i = p.lastIndexOf('=');
  await walk(p.slice(0, i), '', p.slice(i + 1));
}

const errors = [];
let before = 0;
const kept = new Map();
let after = 0;
let next = 0;
await Promise.all(Array.from({ length: Math.min(availableParallelism(), jobs.length) }, async () => {
  while (next < jobs.length) {
    const { src, dst } = jobs[next++];
    const tmp = dst.replace(/\.glb$/, '.tmp.glb');
    try {
      await fs.mkdir(path.dirname(dst), { recursive: true });
      await run(process.execPath, [cli, '-i', src, '-o', tmp, ...FLAGS]);
      const input = await fs.readFile(src);
      const packed = chunks(await fs.readFile(tmp));
      const original = chunks(input);
      const reason = lossy(original.json, packed.json);
      if (reason) {
        kept.set(src, reason);
        await fs.writeFile(dst, input);
        before += input.length;
        after += input.length;
        continue;
      }
      restoreExtras(original.json, packed.json);
      const problems = verify(original.json, packed.json);
      if (problems.length) throw new Error(problems.join('; '));
      const out = assemble(packed);
      await fs.writeFile(dst, out);
      before += input.length;
      after += out.length;
    } catch (e) {
      errors.push(`${src}: ${e.stderr || e.message}`);
    } finally {
      await fs.rm(tmp, { force: true });
    }
  }
}));

if (errors.length) {
  console.error(errors.join('\n'));
  process.exit(1);
}
for (const [src, reason] of kept) console.log(`glbpack: kept ${src}: ${reason}`);
console.log(`glbpack: ${jobs.length} glb, ${(before / 1e6).toFixed(1)} -> ${(after / 1e6).toFixed(1)} MB`);
