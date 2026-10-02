# Viewmodel trace

The client trace records the exact gun definition and pack fingerprints used by the renderer, along with hip/ADS/sprint
state, action and animation layers, selected sight and attachments, authored viewmodel transforms, grip-marker selection,
ADS placement, final render matrices and model axes, and support-hand/arm/handguard/magwell node positions. It reports
whether the model has a skinned arm chain for runtime IK. It samples at 4 Hz while a MineAssault gun is rendered and also
captures meaningful state changes. Files use JSON Lines so partial traces remain readable after an abnormal exit.

1. Launch the current MineAssault client build.
2. Run `/ma trace start` in game. The command prints the trace file path.
3. Reproduce the arm issue with `ia_awp` and `g36k`, then check AKM as the known-good control. Optional markers such as
   `/ma trace mark ia_awp hip`, `/ma trace mark g36k hip`, and `/ma trace mark AKM hip` make state changes easy to find.
4. Exit Minecraft normally. The trace closes on game shutdown. `/ma trace stop` also closes it immediately;
   `/ma trace status` prints its current path and sampled-frame count.

The default output directory for the development client is `run/client/mineassault/diagnostics/`. Each session creates
a new `viewmodel-<UTC timestamp>.jsonl` file and never replaces an earlier trace.
