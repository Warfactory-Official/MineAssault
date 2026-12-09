# Local content source

`T1/` and `T2/` are the only authoritative MAPack pack trees for this checkout. Their pack assets are local and gitignored; `pack-policy.json` records tiers and selects client/testing views. Raw conversion inputs, when present, are kept under gitignored `imports/`.

- T1: Warzone 0.1, TACZ Default, Nakara 1.7, Levka 0.3.0.
- T2: every other installed MAPack by default.
- T3/T4 are not assigned yet.

`client/` and `testing/` contain symbolic links into these tier trees. Dev-run pack directories link to those views. Do not copy a pack into a view. `incoming/` contains disposable conversion candidates and is never an authority. The initial TACZ candidate is linked as a client/testing preview by `pack-policy.json`; the existing T1 TACZ source remains untouched.

The two conversion entry points are `tools/mw_to_mapack.py` and `tools/tacz_to_mapack.py`. They write a new, uniquely named candidate under `incoming/`, convert models to GLB, and validate it. They never write to T1/T2, replace a candidate, or update client/testing links. Review a candidate before manually promoting any files. Existing T1/T2 content is treated as protected regardless of whether an approval marker exists.

To test a candidate without replacing its tier source, explicitly point an entry in `pack-policy.json` at that candidate and run `gradlew linkContentViews`. This changes only a symlink view; it leaves the T1/T2 pack untouched.

View id with no override / tier `source` => newest `incoming/*/MAPack/*/<id>`.
