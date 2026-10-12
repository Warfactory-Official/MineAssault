// node tools/blockbench/live_roundtrip.mjs <port> <model>... | --list <file of paths>
// Drives a running Blockbench (started with --remote-debugging-port=<port>, plugin permissions fs + child_process
// pre-granted in <user data>/plugin_permissions.json): loads mineassault.js, then per model Import -> Export in place.
// Prints one JSON row per model {file, errors (plugin check), error (exception), ms}. Run it on a COPY of the packs,
// then compare_roundtrip.mjs. MineAssaultTools.force.reencode = true (env REENCODE=1): edited-content path.
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

const [port, ...rest] = process.argv.slice(2);
const files = rest[0] === '--list' ? fs.readFileSync(rest[1], 'utf8').trim().split('\n') : rest;
const plugin = path.join(path.dirname(fileURLToPath(import.meta.url)), 'mineassault.js');
const list = await (await fetch(`http://localhost:${port}/json/list`)).json();
const ws = new WebSocket(list.find(p => p.type === 'page').webSocketDebuggerUrl);
await new Promise(r => ws.addEventListener('open', r));
let id = 0;
const pending = new Map();
ws.addEventListener('message', e => {
	const m = JSON.parse(e.data);
	if (m.id && pending.has(m.id)) {
		pending.get(m.id)(m);
		pending.delete(m.id);
	}
});
const run = body => new Promise(resolve => {
	const i = ++id;
	pending.set(i, m => resolve(m.result && m.result.result ? m.result.result.value : {error: JSON.stringify(m.result).slice(0, 800)}));
	ws.send(JSON.stringify({id: i, method: 'Runtime.evaluate',
		params: {expression: `(async () => { ${body} })()`, awaitPromise: true, returnByValue: true}}));
});

// First load: false => no install confirm (a native dialog would block the page).
await run(`if (Plugins.registered.mineassault) await Plugins.registered.mineassault.reload();
	else await new Plugin().loadFromFile({path: ${JSON.stringify(plugin)}, name: 'mineassault.js', content: ''}, false);
	await new Promise(r => setTimeout(r, 300)); return true;`);
for (const file of files) {
	const row = await run(`
		const T = MineAssaultTools;
		T.force.reencode = ${process.env.REENCODE === '1'};
		const file = ${JSON.stringify(path.resolve(file))};
		const t0 = Date.now();
		const row = {file};
		try {
			while (ModelProject.all.length) ModelProject.all[0].close(true);
			const m = file.match(/^(.*)\\/assets\\/([^/]+)\\/models\\/(.+)$/);
			await T.importPackModel(file);
			if (Dialog.open) Dialog.open.close(0);
			row.errors = T.checkProject()[0];
			await T.writePack(m[1], m[2], m[3], []);
			if (Dialog.open) Dialog.open.close(0);
		} catch (e) {
			row.error = String(e && e.stack || e).slice(0, 1500);
			if (Dialog.open) Dialog.open.close(0);
		}
		T.force.reencode = false;
		row.ms = Date.now() - t0;
		return row;`);
	console.log(JSON.stringify(row));
}
ws.close();
