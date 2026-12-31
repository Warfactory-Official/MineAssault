package com.wf.mineassault.pack;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import com.wf.gemrender.gltf.GltfSkeleton;
import com.wf.gemrender.gltf.GltfSkeletonReader;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.anim.PoseSets;
import com.wf.mineassault.pack.PackLoader.Pack;
import com.wf.mineassault.pack.PackLoader.RawDef;
import com.wf.mineassault.pack.def.*;
import com.wf.mineassault.wear.GunClass;
import com.wf.mineassault.wear.PartRole;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.ammo.api.Calibre;
import com.wf.wflib.audio.api.SoundSpec;
import com.wf.wflib.round.api.ImpactTrigger;
import com.wf.wflib.skin.api.Skinnable;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;
import com.wf.wflib.platform.ids.Ids;

/** Cross-reference checks over schema-valid defs. A reference into another pack needs it in {@code requires}. */
final class Validator {
    private static final Logger LOG = LogUtils.getLogger();
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};

    record Tag(Pack pack, String file, List<String> values) {
    }

    /** {@code texture}/{@code glow}: RL of the glTF base / emissive image ({@code glow} falls back). */
    /** {@code fixed}: nodes with a glTF {@code matrix} (not posable => scale hide ignored). */
    private record Model(Set<String> nodes, Set<String> fixed, List<String> animations, Map<String, Float> animationDurations,
                         @Nullable String texture, @Nullable String glow, List<String> files,
                         @Nullable SemanticRig semantic, @Nullable MotionRig motionRig,
                         @Nullable MotionTargetRig motionTargets, Map<String, String> parents) {
        /** {@code node} or one of its ancestors is in {@code names}; returns that name, else null. */
        @Nullable
        String underAny(String node, Set<String> names) {
            for (String n = node; n != null; n = parents.get(n)) {
                if (names.contains(n)) return n;
            }
            return null;
        }
    }

    private final PackLoader loader;
    private final List<Pack> packs;
    private final Map<String, Pack> byId = new HashMap<>();
    private final Map<ResourceLocation, RawDef> raw;
    private final Map<ResourceLocation, Object> defs;
    private final Map<ResourceLocation, Tag> tags;
    private final Map<ResourceLocation, List<ResourceLocation>> calibres = new HashMap<>();
    private final Map<Path, Model> models = new HashMap<>();
    private final Map<ResourceLocation, SemanticRig> semanticRigs = new HashMap<>();
    private final Map<ResourceLocation, MotionRig> motionRigs = new HashMap<>();
    private final Map<ResourceLocation, MotionTargetRig> motionTargets = new HashMap<>();
    private final Map<ResourceLocation, GltfSkeleton> skeletons = new HashMap<>();
    private final Map<Path, Object> parsedModels = new ConcurrentHashMap<>();
    private final Map<ResourceLocation, Object> parsedSkeletons = new ConcurrentHashMap<>();
    private final Map<Pack, Set<String>> closures = new HashMap<>();
    private final List<Content.WflibRef> wflibRefs = new ArrayList<>();
    private final Map<ResourceLocation, Maintenance.Authored> upkeep;

    Validator(PackLoader loader, List<Pack> packs, Map<ResourceLocation, RawDef> raw,
              Map<ResourceLocation, Object> defs, Map<ResourceLocation, Tag> tags,
              Map<ResourceLocation, Maintenance.Authored> upkeep) {
        this.loader = loader;
        this.upkeep = upkeep;
        this.packs = packs;
        this.raw = raw;
        this.defs = defs;
        this.tags = tags;
        packs.forEach(p -> byId.put(p.id, p));
        defs.forEach((id, d) -> {
            if (d instanceof RoundDef r && r.adds()) {
                calibres.computeIfAbsent(r.variant().calibre(), k -> new ArrayList<>()).add(id);
            }
        });
    }

    /** References resolved against WFLib at {@link PackLoader#link}. */
    List<Content.WflibRef> wflibRefs() {
        return List.copyOf(wflibRefs);
    }

    Map<ResourceLocation, SemanticRig> semanticRigs() {
        return Map.copyOf(semanticRigs);
    }

    Map<ResourceLocation, MotionRig> motionRigs() { return Map.copyOf(motionRigs); }

    Map<ResourceLocation, MotionTargetRig> motionTargets() { return Map.copyOf(motionTargets); }

    Map<ResourceLocation, GltfSkeleton> skeletons() { return Map.copyOf(skeletons); }

    /** Server gun posing ({@code GunPoser}) reads pack bytes here: zip packs close after the load. */
    private void skeleton(RawDef d, Pack owner, ResourceLocation model) {
        if (skeletons.containsKey(model)) return;
        try {
            Object read = parsedSkeletons.get(model);
            if (read instanceof IOException e) throw e;
            if (read instanceof RuntimeException e) throw e;
            skeletons.put(model, read != null ? (GltfSkeleton) read : readSkeleton(owner, model));
        } catch (IOException | RuntimeException e) {
            err(d, "model: " + model + " skeleton: " + e);
        }
    }

    private GltfSkeleton readSkeleton(Pack owner, ResourceLocation model) throws IOException {
        try (InputStream in = Files.newInputStream(owner.asset(model, ""))) {
            return GltfSkeletonReader.read(in, rl -> {
                Pack o = ownerOfAsset(owner, rl, "");
                if (o == null) throw new IOException(rl + " missing");
                return Files.readAllBytes(o.asset(rl, ""));
            });
        }
    }

    private void readAhead() {
        packs.forEach(this::closure); // plain HashMap: filled before ownerOfAsset runs on workers
        Set<Path> paths = new LinkedHashSet<>();
        Map<ResourceLocation, Pack> posed = new LinkedHashMap<>();
        defs.forEach((id, d) -> {
            ResourceLocation model = switch (d) {
                case MagazineDef x -> x.display().model();
                case AttachmentDef x -> x.display().model();
                case GunDef x -> x.display().model();
                case MotionDef x -> x.model();
                case GrenadeDef x -> x.display().model();
                case ArmorDef x -> x.display().model();
                case BackpackDef x -> x.display().model();
                default -> null;
            };
            Pack owner = model == null ? null : ownerOfAsset(raw.get(id).pack(), model, "");
            if (owner == null) return;
            paths.add(owner.asset(model, ""));
            if (d instanceof GunDef || d instanceof MotionDef
                    || d instanceof AttachmentDef a && a.weapon() != null && a.weapon().animationFamily() != null) {
                posed.putIfAbsent(model, owner);
            }
        });
        Stream.concat(
                paths.stream().<Runnable>map(p -> () -> parsedModels.put(p, attempt(() -> parse(p)))),
                posed.entrySet().stream().<Runnable>map(e -> () -> parsedSkeletons.put(e.getKey(),
                        attempt(() -> readSkeleton(e.getValue(), e.getKey())))))
                .toList().parallelStream().forEach(Runnable::run);
    }

    private static Object attempt(Callable<?> read) {
        try {
            return read.call();
        } catch (Exception e) {
            return e;
        }
    }

    private void wflib(RawDef d, ResourceLocation id, boolean calibre, String msg) {
        wflibRefs.add(new Content.WflibRef(d.pack().id + ": " + d.file() + ": " + msg, id, calibre));
    }

    void run() {
        readAhead();
        tags.forEach((id, t) -> tag(t, List.of(id), new HashSet<>()));
        defs.forEach((id, d) -> {
            RawDef r = raw.get(id);
            switch (d) {
                case Calibre x -> calibre(r, x);
                case RoundDef x -> round(r, x);
                case MagazineDef x -> magazine(r, x, display(r, x.display()));
                case AttachmentDef x -> attachment(r, x, display(r, x.display()));
                case GunDef x -> gun(r, x, display(r, x.display()));
                case MotionDef x -> motion(r, x);
                case GrenadeDef x -> grenade(r, x, display(r, x.display()));
                case ArmorDef x -> armor(r, x, display(r, x.display()));
                case BackpackDef x -> backpack(r, x, display(r, x.display()));
                case FamilyDef x -> {
                }
                case RecoilDef x -> {
                }
                default -> throw new IllegalStateException(d.toString());
            }
        });
        validateMotionFamilies();
        validateFamilies();
    }

    /**
     * Members: existing guns, reachable ({@code requires}), one family each. {@code parts} on one level only (family
     * or member); part roles within the member's class.
     */
    private void validateFamilies() {
        Map<ResourceLocation, FamilyDef> of = new HashMap<>();
        defs.forEach((id, d) -> {
            if (!(d instanceof FamilyDef f)) {
                return;
            }
            RawDef r = raw.get(id);
            for (ResourceLocation m : f.members()) {
                RawDef g = raw.get(m);
                if (g == null || !g.type().equals("guns")) {
                    err(r, "members: " + m + " is not a gun");
                    continue;
                }
                ref(r, "members " + m, g.pack());
                FamilyDef prev = of.putIfAbsent(m, f);
                if (prev != null) {
                    err(r, "members: " + m + " also in family " + prev.id());
                }
            }
        });
        upkeep.forEach((id, a) -> {
            if (!(defs.get(id) instanceof GunDef g)) {
                return;
            }
            FamilyDef f = of.get(id);
            if (f != null && !a.parts().isEmpty() && !f.maintenance().parts().isEmpty()) {
                err(raw.get(id), "maintenance.parts: family " + f.id() + " sets parts; one level only");
            }
            if (f != null && !a.parts().isEmpty() && f.members().size() > 1) {
                err(raw.get(id), "maintenance.parts: shared family " + f.id() + " part items; set parts on the family");
            }
            Maintenance.Authored fam = f == null ? Maintenance.Authored.NONE : f.maintenance();
            GunClass c = a.gunClass() != null ? a.gunClass() : fam.gunClass() != null ? fam.gunClass()
                    : Maintenance.derive(g);
            for (PartRole role : a.parts().keySet()) {
                if (!c.roles.contains(role)) {
                    err(raw.get(id), "maintenance.parts." + role.key() + ": not a " + c.key() + " role " + c.roles);
                }
            }
            if (f != null) {
                for (PartRole role : fam.parts().keySet()) {
                    if (!c.roles.contains(role)) {
                        err(raw.get(f.id()), "maintenance.parts." + role.key() + ": member " + id + " class "
                                + c.key() + " lacks it");
                    }
                }
            }
        });
    }

    private void motion(RawDef d, MotionDef motion) {
        Pack owner = ownerOfAsset(d.pack(), motion.model(), "");
        if (owner == null || !(motion.model().getPath().endsWith(".glb") || motion.model().getPath().endsWith(".gltf"))) {
            err(d, "model: motion asset " + motion.model() + " missing");
            return;
        }
        ref(d, "model", owner);
        if (owner != d.pack()) {
            err(d, "model: motion assets must be stored in the defining pack so their bytes are handshake-hashed");
        }
        Model info = model(owner, owner.asset(motion.model(), ""), d);
        if (info == null) return;
        if (!info.animations.contains(motion.clip())) {
            err(d, "clip: '" + motion.clip() + "' not in motion asset " + motion.model());
        } else {
            Float duration = info.animationDurations.get(motion.clip());
            if (duration != null && motion.clipEnd() > duration + 1e-4F) {
                err(d, "end + tail: " + motion.clipEnd() + " exceeds clip '" + motion.clip() + "' duration "
                        + duration);
            }
        }
        if (info.motionRig == null) {
            err(d, "model: motion asset needs mineassaultMotionChannel metadata");
            return;
        }
        motionRigs.put(motion.id(), info.motionRig);
        skeleton(d, owner, motion.model());
    }

    private void validateMotionFamilies() {
        Map<String, MotionDef> unique = new HashMap<>();
        for (Object value : defs.values()) {
            if (!(value instanceof MotionDef motion)) continue;
            String key = motion.family() + "/" + motion.action().key();
            MotionDef previous = unique.putIfAbsent(key, motion);
            if (previous != null) {
                err(raw.get(motion.id()), "motion family/action " + key + " also defined by " + previous.id());
            }
        }
        Map<ResourceLocation, MotionDef> motions = new HashMap<>();
        unique.values().forEach(m -> motions.put(m.id(), m));
        validateUnderFamilies(motions);
        for (Object value : defs.values()) {
            if (!(value instanceof GunDef gun) || gun.animationFamily() == null) continue;
            SemanticRig gunRig = semanticRigs.get(gun.id());
            var linked = MotionResolver.withFamilyMotions(motions, gun, gunRig != null && gunRig.selector() != null)
                    .animations();
            for (String key : gun.sounds().keySet()) {
                var m = DefParser.SEGMENT_SOUND.matcher(key);
                if (!m.matches()) continue;
                var segments = linked.get(DefParser.action(m.group(1)));
                int index = Integer.parseInt(m.group(2));
                if (segments == null || index >= segments.size()) {
                    err(raw.get(gun.id()), "sounds." + key + ": no segment " + index + " in animations." + m.group(1)
                            + " (gun or family " + gun.animationFamily() + ")");
                }
                int atom = m.group(4) == null ? 0 : Integer.parseInt(m.group(4));
                String prefix = m.group(1) + "." + index + (m.group(3) == null ? "" : ".t" + m.group(3));
                if (atom > 0 && !gun.sounds().containsKey(prefix + "." + (atom - 1))) {
                    err(raw.get(gun.id()), "sounds." + key + ": atoms play k = 0.. contiguous; " + (atom - 1) + " missing");
                }
                int take = m.group(3) == null ? 0 : Integer.parseInt(m.group(3));
                if (take > 0 && !gun.sounds().containsKey(m.group(1) + "." + index + ".t" + (take - 1) + ".0")) {
                    err(raw.get(gun.id()), "sounds." + key + ": takes play j = 0.. contiguous; t" + (take - 1) + " missing");
                }
            }
            SemanticRig semanticRig = semanticRigs.get(gun.id());
            for (MotionDef motion : motions.values()) {
                MotionRig rig = motion.family().equals(gun.animationFamily()) ? motionRigs.get(motion.id()) : null;
                if (rig == null || gun.animations().containsKey(motion.action())) continue;
                for (MotionChannel channel : rig.channels().keySet()) {
                    if (channel.part() == null || channel.optional()) continue;
                    for (RigRole role : List.of(channel.part(), channel.origin())) {
                        if (semanticRig == null || !semanticRig.has(role)) {
                            err(raw.get(gun.id()), "model: family motion " + motion.id() + " part channel "
                                    + channel.key() + " needs target role " + role.key());
                        }
                    }
                }
            }
            MotionDef fallback = unique.get(gun.animationFamily() + "/inspect");
            if (fallback == null && !gun.animations().containsKey(GunAction.INSPECT)) {
                err(raw.get(gun.id()), "animationFamily: no family inspect motion for " + gun.animationFamily());
                continue;
            }
            if (gun.animations().containsKey(GunAction.INSPECT)) continue;
            ref(raw.get(gun.id()), "animationFamily", raw.get(fallback.id()).pack());
            MotionTargetRig targets = motionTargets.get(gun.display().model());
            MotionRig sourceRig = motionRigs.get(fallback.id());
            if (sourceRig == null) continue;
            for (MotionChannel channel : sourceRig.channels().keySet()) {
                if (channel.requiresTarget() && (targets == null || targets.get(channel) == null)) {
                    err(raw.get(gun.id()), "model: family inspection motion needs target channel " + channel.key());
                }
            }
            for (RigRole contact : sourceRig.contacts().keySet()) {
                SemanticRig rig = semanticRigs.get(gun.id());
                if (targets == null || rig == null || !rig.has(contact) && !MotionChannel.optionalContact(contact)) {
                    err(raw.get(gun.id()), "model: family inspection motion needs target contact " + contact.key());
                }
            }
        }
    }

    /**
     * Underbarrel families: {@code under:} parts + contacts on the attachment's rig; host contacts + weapon / hand
     * targets on every gun whose slots accept it.
     */
    private void validateUnderFamilies(Map<ResourceLocation, MotionDef> motions) {
        for (Object value : defs.values()) {
            if (!(value instanceof AttachmentDef a) || a.weapon() == null || a.weapon().animationFamily() == null) {
                continue;
            }
            RawDef d = raw.get(a.id());
            List<MotionDef> members = motions.values().stream()
                    .filter(m -> m.family().equals(a.weapon().animationFamily())).toList();
            if (members.isEmpty()) {
                err(d, "weapon.animationFamily: no motions in " + a.weapon().animationFamily());
                continue;
            }
            ref(d, "weapon.animationFamily", raw.get(members.getFirst().id()).pack());
            SemanticRig rig = semanticRigs.get(a.id());
            for (MotionDef motion : members) {
                MotionRig source = motionRigs.get(motion.id());
                if (source == null || rig == null || a.weapon().animations().containsKey(motion.action())) continue;
                for (MotionChannel channel : source.underChannels().keySet()) {
                    for (RigRole role : List.of(channel.part(), channel.origin())) {
                        if (!rig.has(role)) {
                            err(d, "model: family motion " + motion.id() + " part channel " + MotionRig.UNDER
                                    + channel.key() + " needs role " + role.key());
                        }
                    }
                }
                for (RigRole role : source.underContacts().keySet()) {
                    if (!rig.has(role) && !MotionChannel.optionalContact(role)) {
                        err(d, "model: family motion " + motion.id() + " needs contact role " + role.key());
                    }
                }
                for (Object v : defs.values()) {
                    if (!(v instanceof GunDef gun) || gun.slots().values().stream()
                            .noneMatch(slot -> slot.accepts().contains(a.id()))) continue;
                    SemanticRig host = semanticRigs.get(gun.id());
                    MotionTargetRig targets = motionTargets.get(gun.display().model());
                    for (RigRole role : source.contacts().keySet()) {
                        if (host == null || !host.has(role) && !MotionChannel.optionalContact(role)) {
                            err(raw.get(gun.id()), "model: accepted underbarrel " + a.id() + " motion " + motion.id()
                                    + " needs contact " + role.key());
                        }
                    }
                    for (MotionChannel channel : source.channels().keySet()) {
                        if (channel.requiresTarget() && (targets == null || targets.get(channel) == null)) {
                            err(raw.get(gun.id()), "model: accepted underbarrel " + a.id() + " motion " + motion.id()
                                    + " needs target channel " + channel.key());
                        }
                    }
                }
            }
        }
    }

    /** Roles read from the posed palette; under a node scaled to 0 they collapse onto that node's origin. */
    private static final List<RigRole> POSED_ROLES = List.of(RigRole.GRIP_RIGHT, RigRole.GRIP_LEFT,
            RigRole.MAG_SOCKET, RigRole.MUZZLE, RigRole.EJECT);

    private void semanticFramesVisible(RawDef d, GunDef g, Model info) {
        Set<String> hidden = new HashSet<>(g.hide());
        g.parts().roundNodes().keySet().forEach(hidden::add);
        g.parts().shellNodes().keySet().forEach(hidden::add);
        g.parts().magazineRender().values().forEach(r -> hidden.addAll(r.hide()));
        g.slots().values().forEach(sd -> hidden.addAll(sd.hide()));
        g.slots().values().forEach(sd -> sd.placement().values().forEach(pl -> hidden.addAll(pl.hide())));
        List<RigNode> frames = new ArrayList<>();
        for (RigRole role : POSED_ROLES) {
            if (info.semantic.has(role)) frames.add(info.semantic.require(role));
        }
        for (SemanticInterface mount : info.semantic.interfaces().values()) {
            for (RigRole role : List.of(RigRole.MOUNT_SOCKET, RigRole.RAIL_START, RigRole.RAIL_END)) {
                if (mount.get(role) != null) frames.add(mount.get(role));
            }
        }
        for (RigNode frame : frames) {
            String under = info.underAny(frame.gltfNodeName(), hidden);
            if (under != null) {
                err(d, "model " + g.display().model() + ": semantic role " + frame.role().key() + " on "
                        + frame.gltfNodeName() + " sits under hideable node " + under);
            }
        }
    }

    private void err(RawDef d, String msg) {
        loader.problem(d.pack(), d.file(), msg);
    }

    private void ref(RawDef d, String where, @Nullable Pack owner) {
        if (unrequired(d.pack(), owner)) {
            err(d, where + ": references pack " + owner.id + " not in mineassault.requires");
        }
    }

    private static boolean unrequired(Pack from, @Nullable Pack owner) {
        return owner != null && owner != from && !from.requires.contains(owner.id);
    }

    /** Several packs may ship one path: {@code from}, then its requires, then its closure, then any. */
    @Nullable
    private Pack owner(Pack from, Predicate<Pack> has) {
        if (has.test(from)) {
            return from;
        }
        Set<String> c = closure(from);
        Pack inClosure = null, any = null;
        for (Pack p : packs) {
            if (!has.test(p)) {
                continue;
            }
            if (from.requires.contains(p.id)) {
                return p;
            }
            if (inClosure == null && c.contains(p.id)) {
                inClosure = p;
            }
            if (any == null) {
                any = p;
            }
        }
        return inClosure != null ? inClosure : any;
    }

    @Nullable
    private Pack ownerOfAsset(Pack from, ResourceLocation rl, String kind) {
        return owner(from, p -> Files.isRegularFile(p.asset(rl, kind)));
    }

    private Set<String> closure(Pack p) {
        return closures.computeIfAbsent(p, k -> {
            Set<String> seen = new HashSet<>(Set.of(p.id));
            Deque<Pack> todo = new ArrayDeque<>(List.of(p));
            while (!todo.isEmpty()) {
                for (String r : todo.pop().requires) {
                    Pack q = byId.get(r);
                    if (q != null && seen.add(r)) {
                        todo.push(q);
                    }
                }
            }
            return seen;
        });
    }

    /**
     * Pack calibre: defined in a pack of the closure, and one of its rounds there (calibres are open sets). Else a
     * WFLib calibre, checked at {@link PackLoader#link}.
     */
    private void reachableRound(RawDef d, ResourceLocation cal, String where) {
        if (!(defs.get(cal) instanceof Calibre)) {
            wflib(d, cal, true, where + ": calibre " + cal + " unknown (no pack calibre, not in WFLib)");
            return;
        }
        Set<String> c = closure(d.pack());
        if (!c.contains(raw.get(cal).pack().id)) {
            err(d, where + ": calibre " + cal + " in pack " + raw.get(cal).pack().id + " not in requires");
        }
        if (calibres.getOrDefault(cal, List.of()).stream().noneMatch(r -> c.contains(raw.get(r).pack().id))) {
            err(d, where + ": no round of calibre " + cal + " in pack or its requires");
        }
    }

    // ------------------------------------------------------------------ display

    /** Null: no model, or model missing / unreadable (reported). */
    @Nullable
    private Model display(RawDef d, Display disp) {
        ResourceLocation model = disp.model();
        if (model == null) {
            if (!disp.skins().isEmpty()) {
                err(d, "skins: skins without model");
            }
            return null;
        }
        Pack owner = ownerOfAsset(d.pack(), model, "");
        if (owner == null || !(model.getPath().endsWith(".gltf") || model.getPath().endsWith(".glb"))) {
            err(d, "model: " + model + " missing");
            return null;
        }
        ref(d, "model", owner);
        Model m = model(owner, owner.asset(model, ""), d);
        if (m == null) {
            return null;
        }
        for (String f : m.files) {
            if (!JsonIn.isRl(f) || !Files.isRegularFile(owner.asset(Ids.parse(f), ""))) {
                err(d, "model: file " + f + " missing");
            }
        }
        int[] texture = size(owner, m.texture), glow = size(owner, m.glow);
        for (Skinnable.Skin s : disp.skins()) {
            skinImage(d, s, "texture", s.texture(), texture);
            if (s.glow() != null) {
                skinImage(d, s, "glow", s.glow(), glow);
            }
        }
        return m;
    }

    private void skinImage(RawDef d, Skinnable.Skin s, String kind, ResourceLocation rl, @Nullable int[] expected) {
        Pack o = ownerOfAsset(d.pack(), rl, "");
        if (o == null) {
            err(d, "skins: skin " + s.name() + " " + kind + " " + rl + " missing");
            return;
        }
        ref(d, "skins", o);
        if (expected != null && !Arrays.equals(png(o.asset(rl, "")), expected)) {
            err(d, "skins: skin " + s.name() + " " + kind + " size != glTF " + kind + " image "
                    + Arrays.toString(expected));
        }
    }

    @Nullable
    private int[] size(Pack from, @Nullable String rl) {
        if (rl == null || !JsonIn.isRl(rl)) {
            return null;
        }
        Pack o = ownerOfAsset(from, Ids.parse(rl), "");
        return o == null ? null : png(o.asset(Ids.parse(rl), ""));
    }

    @Nullable
    private static int[] png(Path p) {
        byte[] h = new byte[24];
        try (InputStream in = Files.newInputStream(p)) {
            if (in.readNBytes(h, 0, 24) != 24 || !Arrays.equals(Arrays.copyOf(h, 8), PNG)) {
                return null;
            }
        } catch (IOException e) {
            return null;
        }
        ByteBuffer b = ByteBuffer.wrap(h, 16, 8);
        return new int[]{b.getInt(), b.getInt()};
    }

    @Nullable
    private Model model(Pack owner, Path path, RawDef d) {
        if (models.containsKey(path)) {
            return models.get(path);
        }
        Model m = null;
        try {
            Object read = parsedModels.get(path);
            m = read instanceof Exception e ? raise(e) : read != null ? (Model) read : parse(path);
        } catch (Exception e) {
            loader.problem(owner, owner.root.relativize(path).toString(), "invalid glTF: " + e);
            err(d, "model: unreadable");
        }
        models.put(path, m);
        return m;
    }

    private static Model raise(Exception e) throws Exception {
        throw e;
    }

    private static Model parse(Path path) throws Exception {
        JsonObject g = GlbJson.read(path);
        Set<String> nodes = new HashSet<>(), fixed = new HashSet<>();
        array(g, "nodes").forEach(n -> {
            String name = str(n, "name");
            if (name != null) {
                nodes.add(name);
                if (n instanceof JsonObject o && o.has("matrix")) {
                    fixed.add(name);
                }
            }
        });
        Map<String, String> parents = new HashMap<>();
        JsonArray nodeArray = array(g, "nodes");
        for (JsonElement n : nodeArray) {
            String name = str(n, "name");
            if (name == null || !(n instanceof JsonObject o) || !o.has("children")) continue;
            for (JsonElement child : o.getAsJsonArray("children")) {
                String childName = str(nodeArray.get(child.getAsInt()), "name");
                if (childName != null) parents.put(childName, name);
            }
        }
        List<String> anims = new ArrayList<>();
        Map<String, Float> animationDurations = new HashMap<>();
        for (JsonElement animationElement : array(g, "animations")) {
            JsonObject animation = animationElement.getAsJsonObject();
            String animationName = str(animation, "name");
            anims.add(animationName);
            float duration = 0;
            for (JsonElement samplerElement : array(animation, "samplers")) {
                JsonObject sampler = samplerElement.getAsJsonObject();
                int input = sampler.get("input").getAsInt();
                JsonArray accessors = array(g, "accessors");
                if (input >= 0 && input < accessors.size()) {
                    JsonObject accessor = accessors.get(input).getAsJsonObject();
                    JsonArray max = accessor.getAsJsonArray("max");
                    if (max != null && !max.isEmpty()) duration = Math.max(duration, max.get(0).getAsFloat());
                }
            }
            if (animationName != null) animationDurations.put(animationName, duration);
        }
        String base = null, glow = null;
        for (JsonElement mat : array(g, "materials")) {
            JsonObject ex = obj(mat, "extras");
            if (ex != null && ex.has("textureSlot")) {
                throw new IllegalArgumentException("material extras.textureSlot: arms are not weapon assets");
            }
        }
        for (JsonElement mat : array(g, "materials")) {
            JsonObject pbr = obj(mat, "pbrMetallicRoughness");
            JsonObject t = pbr == null ? null : obj(pbr, "baseColorTexture");
            if (t != null) {
                base = image(g, t);
                JsonObject e = obj(mat, "emissiveTexture");
                if (e != null) {
                    glow = image(g, e);
                }
                break;
            }
        }
        List<String> files = new ArrayList<>();
        for (String k : new String[]{"buffers", "images"}) {
            array(g, k).forEach(b -> {
                JsonObject ex = obj(b, "extras");
                String r = ex == null ? null : str(ex, "resourceLocation");
                if (r != null) {
                    files.add(r);
                }
            });
        }
        ModelFrames anchors = ModelFrames.read(g);
        if (hasInterfaceMetadataWithoutRole(g)) {
            throw new IllegalArgumentException("mineassaultInterface must be paired with mineassaultRole");
        }
        SemanticRig semantic = SemanticRig.hasMetadata(g) ? SemanticRig.read(g, anchors) : null;
        boolean hasMotionRig = MotionRig.hasMetadata(g);
        boolean hasMotionTargets = MotionTargetRig.hasMetadata(g);
        if (MotionRig.hasContacts(g) && !hasMotionRig) {
            throw new IllegalArgumentException("mineassaultMotionContact frames belong to motion assets");
        }
        MotionRig motionRig = hasMotionRig ? MotionRig.read(g, anchors) : null;
        MotionTargetRig motionTargetRig = hasMotionTargets ? MotionTargetRig.read(g, anchors) : null;
        return new Model(nodes, Set.copyOf(fixed), anims, animationDurations, base, glow != null ? glow : base, files, semantic,
                motionRig, motionTargetRig, Map.copyOf(parents));
    }

    private static boolean hasInterfaceMetadataWithoutRole(JsonObject gltf) {
        for (JsonElement element : array(gltf, "nodes")) {
            JsonObject extras = obj(element, "extras");
            if (extras != null && extras.has("mineassaultInterface") && !extras.has("mineassaultRole")) return true;
        }
        return false;
    }

    @Nullable
    private static String image(JsonObject g, JsonObject textureRef) {
        JsonObject tex = array(g, "textures").get(textureRef.get("index").getAsInt()).getAsJsonObject();
        JsonObject img = array(g, "images").get(tex.get("source").getAsInt()).getAsJsonObject();
        JsonObject ex = obj(img, "extras");
        return ex == null ? null : str(ex, "resourceLocation");
    }

    private static JsonArray array(JsonObject o, String k) {
        return o.get(k) instanceof JsonArray a ? a : new JsonArray();
    }

    @Nullable
    private static JsonObject obj(JsonElement o, String k) {
        return o instanceof JsonObject j && j.get(k) instanceof JsonObject v ? v : null;
    }

    @Nullable
    private static String str(JsonElement o, String k) {
        return o instanceof JsonObject j && j.has(k) && j.get(k).isJsonPrimitive() ? j.get(k).getAsString() : null;
    }

    // ------------------------------------------------------------------ types

    private void calibre(RawDef d, Calibre c) {
        if (calibres.getOrDefault(c.id(), List.of()).isEmpty()) {
            err(d, "no round of calibre " + c.id() + " in any pack");
        }
    }

    private void round(RawDef d, RoundDef r) {
        r.sounds().forEach((k, s) -> sound(d, k, s));
        if (!r.adds()) {
            if (defs.get(r.ref()) instanceof RoundDef target && target.adds()) {
                ref(d, "variant", raw.get(r.ref()).pack());
            } else if (defs.get(r.ref()) instanceof RoundDef) {
                err(d, "variant: " + r.ref() + " is itself a reference");
            } else {
                wflib(d, r.ref(), false, "variant: " + r.ref() + " unknown (no pack round, not in WFLib)");
            }
            return;
        }
        AmmoVariant v = r.variant();
        ResourceLocation cal = v.calibre();
        if (defs.get(cal) instanceof Calibre) {
            ref(d, "calibre", raw.get(cal).pack());
        } else {
            wflib(d, cal, true, "calibre: calibre " + cal + " unknown (no pack calibre, not in WFLib)");
        }
        for (int k = 0; k < v.effects().size(); k++) {
            ImpactTrigger on = v.effects().get(k).on();
            if ((on == ImpactTrigger.PIERCE_IN || on == ImpactTrigger.PIERCE_OUT)
                    && (v.blockPen() <= 0 || v.motor() != null)) {
                err(d, "effects[" + k + "].on: " + on.key + " never fires without blockPen (rockets never pierce)");
            }
        }
        roundModel(d, "look.model", v.look().model());
        roundModel(d, "heldModel", r.heldModel());
    }

    private void roundModel(RawDef d, String key, @Nullable ResourceLocation model) {
        if (model == null) {
            return;
        }
        if (!model.getPath().endsWith(".gltf") && !model.getPath().endsWith(".glb")) {
            err(d, key + ": " + model + " not a .gltf / .glb");
            return;
        }
        Pack owner = ownerOfAsset(d.pack(), model, "");
        if (owner == null) {
            err(d, key + ": " + model + " missing");
        } else {
            ref(d, key, owner);
        }
    }

    private void grenade(RawDef d, GrenadeDef g, @Nullable Model info) {
        if (requireModel(d, g.display(), info)) {
            semanticRigs.put(d.id(), info.semantic);
            RigValidator.grenade(info.semantic).forEach(message ->
                    err(d, "model " + g.display().model() + ": semantic rig: " + message));
        }
    }

    /** WFLib / GemRender armour frame: {@code ArmorRig.DEFAULT_BONES} as scene roots (AHF bends them). */
    static final List<String> ARMOR_BONES = List.of("head", "body", "left_arm", "right_arm", "left_leg", "right_leg");

    private void armor(RawDef d, ArmorDef a, @Nullable Model info) {
        pouches(d, a.pouches());
        a.gear().values().forEach(g -> pouches(d, g.pouches()));
        if (a.overlay() != null) {
            a.overlay().stages().forEach(st -> png(d, st.texture(), "overlay"));
        }
        if (a.slot().gear != null && !a.display().skins().isEmpty()) {
            err(d, "skins: not supported on slot " + a.slot().key());
        }
        if (a.slot() == ArmorDef.ArmorSlot.INSERT || a.slot() == ArmorDef.ArmorSlot.FILTER) {
            if (a.display().model() != null || !a.display().skins().isEmpty()) {
                err(d, a.slot().key() + ": flat icon only (no model, no skins)");
            }
            return;
        }
        if (a.display().model() == null) {
            err(d, "model: required");
            return;
        }
        if (info == null) {
            return;
        }
        List<String> bones = ARMOR_BONES.stream().filter(info.nodes()::contains).toList();
        if (bones.isEmpty()) {
            err(d, "model " + a.display().model() + ": none of the armour bones " + ARMOR_BONES);
        }
        bones.stream().filter(b -> info.parents().containsKey(b)).forEach(b ->
                err(d, "model " + a.display().model() + ": bone " + b + " has parent " + info.parents().get(b)
                        + " (bones are scene roots)"));
        if (a.slot() == ArmorDef.ArmorSlot.MASK && (!info.nodes().contains("head") || info.parents().containsKey("head"))) {
            err(d, "model " + a.display().model() + ": needs scene root bone head");
        }
        if (a.nvgMount() && !"head".equals(info.underAny(info.parents().get(NVG_SOCKET), Set.of("head")))) {
            err(d, "nvgMount: model " + a.display().model() + " has no " + NVG_SOCKET + " under head");
        }
    }

    static final String NVG_SOCKET = "socket_nvg";

    private void backpack(RawDef d, BackpackDef b, @Nullable Model info) {
        pouches(d, b.pouches());
        b.gear().values().forEach(g -> pouches(d, g.pouches()));
        if (b.display().model() == null) {
            err(d, "model: required");
            return;
        }
        if (!b.display().skins().isEmpty()) {
            err(d, "skins: not supported on backpacks");
        }
        if (info != null && (!info.nodes().contains("body") || info.parents().containsKey("body"))) {
            err(d, "model " + b.display().model() + ": needs scene root bone body");
        }
    }

    private void magazine(RawDef d, MagazineDef m, @Nullable Model info) {
        if (info != null && semantic(d, info)) {
            semanticRigs.put(d.id(), info.semantic);
            RigValidator.magazine(m, info.semantic).forEach(message ->
                    err(d, "model " + m.display().model() + ": semantic rig: " + message));
        }
        reachableRound(d, m.calibre(), "calibre");
        if (m.feed() != MagazineDef.Feed.BELT && m.maxLinks() != 1) {
            err(d, "maxLinks: maxLinks on a box magazine");
        }
        if (!m.roundNodes().isEmpty() && m.display().model() == null) {
            err(d, "roundNodes: roundNodes without model");
        }
        for (String n : m.roundNodes().keySet()) {
            node(d, info == null ? null : info.nodes, n, "roundNodes");
        }
    }

    /** Tag members expanded; duplicates dropped, first wins. Internal / cell feed => none. */
    List<ResourceLocation> acceptedMagazines(GunDef g) {
        GunDef.Accepts a = switch (g.feed()) {
            case GunDef.Feed.Magazine m -> m.accepts();
            case GunDef.Feed.Belt b -> b.accepts();
            case GunDef.Feed.Internal i -> null;
            case GunDef.Feed.Cell c -> null;
        };
        if (a == null) {
            return List.of();
        }
        Set<ResourceLocation> out = new LinkedHashSet<>();
        members(values(a), List.of(), out);
        return List.copyOf(out);
    }

    private static List<String> values(GunDef.Accepts a) {
        return a.tag() != null ? List.of("#" + a.tag()) : a.ids().stream().map(Object::toString).toList();
    }

    /** Resolution only: missing tags and cycles skipped, reported by {@link #tag}. */
    private void members(List<String> values, List<ResourceLocation> stack, Set<ResourceLocation> out) {
        for (String v : values) {
            if (!v.startsWith("#")) {
                out.add(Ids.parse(v));
                continue;
            }
            ResourceLocation tid = Ids.parse(v.substring(1));
            Tag t = tags.get(tid);
            if (t != null && !stack.contains(tid)) {
                List<ResourceLocation> next = new ArrayList<>(stack);
                next.add(tid);
                members(t.values(), next, out);
            }
        }
    }

    private static boolean itemDef(@Nullable Object d) {
        return d instanceof MagazineDef || d instanceof GunDef || d instanceof AttachmentDef || d instanceof GrenadeDef
                || d instanceof ArmorDef || d instanceof BackpackDef;
    }

    /** {@code accepts}: plain pack ids = item defs; pack tags referenced need {@code requires}; the rest is foreign. */
    private void pouches(RawDef d, List<PouchDef> pouches) {
        for (PouchDef p : pouches) {
            for (String v : p.accepts()) {
                if (v.startsWith("#")) {
                    Tag t = tags.get(Ids.parse(v.substring(1)));
                    if (t != null) {
                        ref(d, "pouches tag " + v, t.pack());
                    }
                    continue;
                }
                RawDef m = raw.get(Ids.parse(v));
                if (m != null) {
                    if (!itemDef(defs.get(m.id()))) {
                        err(d, "pouches: " + v + " is not an item def");
                    }
                    ref(d, "pouches", m.pack());
                }
            }
        }
    }

    /** {@code accepts} -> item ids (pack tags expanded) + item tags ({@code #} not a pack tag). */
    List<PouchDef> resolve(List<PouchDef> pouches) {
        List<PouchDef> out = new ArrayList<>(pouches.size());
        for (PouchDef p : pouches) {
            Set<ResourceLocation> items = new LinkedHashSet<>();
            Set<ResourceLocation> itemTags = new LinkedHashSet<>();
            for (String v : p.accepts()) {
                if (v.startsWith("#") && !tags.containsKey(Ids.parse(v.substring(1)))) {
                    itemTags.add(Ids.parse(v.substring(1)));
                } else {
                    members(List.of(v), List.of(), items);
                }
            }
            out.add(p.resolved(items, itemTags));
        }
        return out;
    }

    /** Every tag once, referenced or not; problems charged to the tag's own pack. {@code stack}: path from it. */
    private void tag(Tag root, List<ResourceLocation> stack, Set<ResourceLocation> seen) {
        Tag t = tags.get(stack.getLast());
        boolean top = stack.size() == 1;
        for (String v : t.values()) {
            if (!v.startsWith("#")) {
                if (top) {
                    RawDef m = raw.get(Ids.parse(v));
                    if (m == null || !itemDef(defs.get(m.id()))) {
                        tagErr(root, v + ": no such item def");
                    } else if (unrequired(root.pack(), m.pack())) {
                        tagErr(root, v + ": references pack " + m.pack().id + " not in mineassault.requires");
                    }
                }
                continue;
            }
            ResourceLocation tid = Ids.parse(v.substring(1));
            Tag next = tags.get(tid);
            if (top && next == null) {
                tagErr(root, "tag " + v + " missing");
            } else if (top && unrequired(root.pack(), next.pack())) {
                tagErr(root, "tag " + v + ": references pack " + next.pack().id + " not in mineassault.requires");
            }
            if (stack.getFirst().equals(tid)) {
                List<String> chain = new ArrayList<>(stack.stream().map(Object::toString).toList());
                chain.add(tid.toString());
                tagErr(root, "tag cycle " + String.join(" -> ", chain));
            } else if (next != null && seen.add(tid)) {
                List<ResourceLocation> deeper = new ArrayList<>(stack);
                deeper.add(tid);
                tag(root, deeper, seen);
            }
        }
    }

    private void tagErr(Tag t, String msg) {
        loader.problem(t.pack(), t.file(), "values: " + msg);
    }

    private void attachment(RawDef d, AttachmentDef a, @Nullable Model m) {
        if (requireModel(d, a.display(), m)) {
            semanticRigs.put(d.id(), m.semantic);
            for (String message : RigValidator.attachment(a, m.semantic)) {
                err(d, "model " + a.display().model() + ": semantic rig: " + message);
            }
            a = a.withSemanticRig(m.semantic);
            defs.put(a.id(), a);
            if (a.weapon() != null && a.weapon().animationFamily() != null) {
                skeleton(d, ownerOfAsset(d.pack(), a.display().model(), ""), a.display().model());
            }
        }
        AttachmentDef.Magnifier mag = a.magnifier();
        if (mag != null && mag.channel() == null && !Slot.MAGNIFIER.equals(a.slot())) {
            err(d, "magnifier: slot " + a.slot().key() + " (magnifier slot only)");
        }
        if (mag != null && mag.channel() != null) {
            if (Slot.MAGNIFIER.equals(a.slot())) {
                err(d, "magnifier.channel: magnifier slot takes zoom + folded");
            }
            boolean other = false, own = false;
            for (int channel = 0; channel < a.sightCount(); channel++) {
                boolean is = a.sight(channel).channelId().equals(mag.channel());
                own |= is;
                other |= !is;
            }
            if (!own || !other) {
                err(d, "magnifier.channel: '" + mag.channel() + "' must be one of >= 2 sight channels");
            }
        }
        slots(d, a.slots(), m, Map.of());
        if (a.weapon() != null) {
            if (a.weapon().feed() instanceof GunDef.Feed.Internal in) {
                in.calibres().forEach(c -> reachableRound(d, c, "weapon.feed.internal calibre " + c));
            }
            a.weapon().sounds().forEach((k, s) -> sound(d, "weapon." + k, s));
            ladder(d, a.weapon(), "weapon.ads.ladder");
            clips(d, a.weapon(), m, "weapon.animations.");
            if (a.sightCount() > 0) {
                err(d, "weapon + sight unsupported (one zero per mount)");
            }
        }
        for (int channel = 0; channel < a.sightCount(); channel++) {
            AttachmentDef.Sight sight = a.sight(channel);
            String where = "sight.channels[" + channel + "]";
            png(d, sight.reticle(), where + ".reticle");
            png(d, sight.mask(), where + ".mask");
        }
    }

    /** Guns and attachments: model with a semantic rig; false => reported. */
    private boolean requireModel(RawDef d, Display display, @Nullable Model m) {
        if (display.model() == null) {
            err(d, "model: required (semantic rig)");
            return false;
        }
        return m != null && semantic(d, m);
    }

    private boolean semantic(RawDef d, Model m) {
        if (m.semantic == null) {
            err(d, "model: no mineassaultRole frames");
            return false;
        }
        return true;
    }

    private void png(RawDef d, @Nullable ResourceLocation rl, String where) {
        if (rl == null) {
            return;
        }
        if (rl.getNamespace().equals(MineAssault.MOD_ID)) {
            if (Validator.class.getResource("/assets/" + MineAssault.MOD_ID + "/" + rl.getPath()) == null
                    || !rl.getPath().endsWith(".png")) {
                err(d, where + ": " + rl + " not built in");
            }
            return;
        }
        Pack o = ownerOfAsset(d.pack(), rl, "");
        if (o == null || !rl.getPath().endsWith(".png")) {
            err(d, where + ": " + rl + " missing");
        } else {
            ref(d, where, o);
        }
    }

    /**
     * Gun slots or an attachment's own ({@code rails} empty; rail = its model's RAIL_START / RAIL_END interface).
     * Kind-keyed slot accepts that kind or {@link Slot#MOUNT} adapters. Rail slots: every accepted attachment has a
     * MOUNT -> MOUNT_END footprint no longer than the rail; defaults on one rail fit side by side.
     */
    private void slots(RawDef d, Map<Slot, GunDef.SlotDef> slots, @Nullable Model info,
                       Map<String, GunDef.Rail> rails) {
        Map<String, Float> defaultLength = new HashMap<>();
        GunDef gun = defs.get(d.id()) instanceof GunDef g && g.semanticRig() != null ? g : null;
        AttachmentDef self = defs.get(d.id()) instanceof AttachmentDef a && a.semanticRig() != null ? a : null;
        float host = gun != null ? gun.metresPerUnit() : self != null
                ? self.metresPerUnit(GunDef.MODEL_METRES_PER_UNIT) : GunDef.MODEL_METRES_PER_UNIT;
        Function<String, Float> railLength = r -> gun != null ? gun.railLengthMm(r)
                : SemanticMount.railLengthMm(self.semanticRig().interfaceById(r), host);
        slots.forEach((slot, sd) -> {
            String where = "slots." + slot.key();
            boolean rail = sd.rail() != null && (rails.containsKey(sd.rail()) || self != null
                    && self.semanticRig().interfaceById(sd.rail()) != null
                    && self.semanticRig().interfaceById(sd.rail()).get(RigRole.RAIL_START) != null
                    && self.semanticRig().interfaceById(sd.rail()).get(RigRole.RAIL_END) != null);
            if (sd.rail() != null && !rail) {
                err(d, where + ".rail: no rail '" + sd.rail() + "'");
            }
            for (Slot x : sd.excludes()) {
                if (x.equals(slot) || !slots.containsKey(x)) {
                    err(d, where + ".excludes " + x.key() + ": no sibling slot");
                }
            }
            for (ResourceLocation a : sd.accepts()) {
                if (!(defs.get(a) instanceof AttachmentDef ad)) {
                    err(d, where + ".accepts " + a + ": no such attachment");
                } else if (Slot.KINDS.contains(slot) && !ad.slot().equals(slot) && !ad.slot().equals(Slot.MOUNT)) {
                    err(d, where + ".accepts " + a + ": attachment slot " + ad.slot().key());
                } else {
                    ref(d, where, raw.get(a).pack());
                    if (rail && (gun != null || self != null) && ad.semanticRig() != null) {
                        if (!ad.semanticRig().has(RigRole.MOUNT_END)) {
                            err(d, where + ".accepts " + a + ": rail attachment needs a mount_end frame");
                            continue;
                        }
                        float length = railLength.apply(sd.rail());
                        float footprint = ad.mountingFootprintMm(host);
                        if (footprint <= 0 || footprint > length) {
                            err(d, where + ".accepts " + a + ": mount footprint " + footprint + " mm off rail "
                                    + sd.rail() + " (" + length + " mm)");
                        }
                    }
                }
            }
            if (sd.defaultAttachment() != null && !sd.accepts().contains(sd.defaultAttachment())) {
                err(d, where + ".default: not in accepts");
            } else if (rail && (gun != null || self != null) && sd.defaultAttachment() != null
                    && defs.get(sd.defaultAttachment()) instanceof AttachmentDef ad && ad.semanticRig() != null
                    && ad.semanticRig().has(RigRole.MOUNT_END)) {
                defaultLength.merge(sd.rail(), ad.mountingFootprintMm(host), Float::sum);
            }
            sd.hide().forEach(n -> toggled(d, info, n, where + ".hide"));
            sd.placement().forEach((a, pl) -> {
                if (!sd.accepts().contains(a)) {
                    err(d, where + ".placement " + a + ": not in accepts");
                }
                pl.hide().forEach(n -> toggled(d, info, n, where + ".placement." + a + " hide/show"));
                pl.show().forEach(n -> toggled(d, info, n, where + ".placement." + a + " hide/show"));
            });
        });
        defaultLength.forEach((r, len) -> {
            float length = railLength.apply(r);
            if (len > length) {
                err(d, "slots: defaults on rail " + r + " need " + len + " mm, rail " + length);
            }
        });
    }

    private void gun(RawDef d, GunDef g, @Nullable Model info) {
        if (info != null && info.motionTargets != null) {
            motionTargets.put(g.display().model(), info.motionTargets);
        }
        if (requireModel(d, g.display(), info)) {
            semanticRigs.put(d.id(), info.semantic);
            skeleton(d, ownerOfAsset(d.pack(), g.display().model(), ""), g.display().model());
            String modelPath = g.display().model().toString();
            RigValidator.gun(g, info.semantic, false).forEach(message ->
                    err(d, "model " + modelPath + ": semantic rig: " + message));
            g = g.withSemanticRig(info.semantic);
            defs.put(g.id(), g);
            semanticFramesVisible(d, g, info);
        }
        switch (g.feed()) {
            case GunDef.Feed.Internal in -> in.calibres()
                    .forEach(c -> reachableRound(d, c, "feed.internal calibre " + c));
            case GunDef.Feed.Magazine m -> magazineFeed(d, "magazine", m.accepts(), MagazineDef.Feed.BOX);
            case GunDef.Feed.Belt b -> {
                magazineFeed(d, "belt", b.accepts(), MagazineDef.Feed.BELT);
                if (info != null && info.semantic != null && !info.semantic.has(RigRole.BELT_EXIT)) {
                    beltExit(d, b.accepts());
                }
            }
            case GunDef.Feed.Cell c -> {
                if (c.round() != null) {
                    round(d, c.round(), "feed.round");
                }
            }
        }
        if (g.poseSet() != null && !PoseSets.IDS.contains(g.poseSet())) {
            ResourceLocation poseSet = g.poseSet();
            Pack owner = owner(d.pack(), p -> p.poses.containsKey(poseSet));
            if (owner == null) {
                err(d, "thirdPerson.animation: no pose set " + g.poseSet() + " (assets/" + g.poseSet().getNamespace()
                        + "/" + PackLoader.POSES + "/" + g.poseSet().getPath() + ".glb)");
            }
            ref(d, "thirdPerson.animation", owner);
        }
        Set<String> nodes = info == null ? null : info.nodes;
        for (String n : g.hide()) {
            toggled(d, info, n, "hide");
        }
        parts(d, g, info);
        ladder(d, g, "ads.ladder");
        if (g.semanticRig() != null) {
            for (String rail : g.rails().keySet()) {
                SemanticInterface frames = g.semanticRig().interfaceById(rail);
                if (frames == null || frames.get(RigRole.RAIL_START) == null) {
                    err(d, "rails." + rail + ": model needs rail_start/rail_end interface '" + rail + "'");
                }
            }
        }
        slots(d, g.slots(), info, g.rails());
        clips(d, g, info, "animations.");
        unclipped(d, g);
        g.sprint().nodes().forEach(n -> node(d, nodes, n, "animations.sprint.nodes"));
        g.sounds().forEach((k, s) -> sound(d, k, s));
    }

    private void ladder(RawDef d, GunDef g, String where) {
        ResourceLocation lr = g.ads().ladder();
        if (lr != null) {
            round(d, lr, where);
        }
    }

    /** Pack round or WFLib variant {@code id}. */
    private void round(RawDef d, ResourceLocation id, String where) {
        if (defs.get(id) instanceof RoundDef) {
            ref(d, where, raw.get(id).pack());
        } else {
            wflib(d, id, false, where + ": " + id + " unknown (no pack round, not in WFLib)");
        }
    }

    private void clips(RawDef d, GunDef g, @Nullable Model info, String where) {
        for (Map.Entry<GunAction, List<GunDef.Segment>> en : g.animations().entrySet()) {
            List<GunDef.Segment> segs = en.getValue();
            for (int i = 0; i < segs.size(); i++) {
                String clip = segs.get(i).clip();
                String at = where + en.getKey().key() + "[" + i + "]";
                if (clip.startsWith(MotionDef.CLIP_PREFIX)) {
                    ResourceLocation id = Ids.tryParse(clip.substring(MotionDef.CLIP_PREFIX.length()));
                    if (id == null || !(defs.get(id) instanceof MotionDef m)) {
                        err(d, at + ": no motion " + clip.substring(MotionDef.CLIP_PREFIX.length()));
                    } else {
                        if (segs.get(i).start() < m.start() - 1e-4F || segs.get(i).end() > m.clipEnd() + 1e-4F) {
                            err(d, at + ": window outside motion " + id + " [" + m.start() + ", " + m.clipEnd() + "]");
                        }
                        ref(d, at, raw.get(id).pack());
                    }
                    continue;
                }
                if (info != null && !clip.equals("*") && !info.animations.contains(clip)) {
                    err(d, at + ": clip '" + clip + "' not in model "
                            + info.animations);
                }
            }
        }
    }

    private void unclipped(RawDef d, GunDef g) {
        Map<String, List<GunDef.Segment>> refs = new LinkedHashMap<>();
        g.animations().forEach((a, segs) -> refs.put(a.key(), segs));
        g.layers().forEach((name, l) -> {
            if (l.enter() != null) refs.put(name + ".enter", List.of(l.enter()));
            if (l.loop() != null) refs.put(name + ".loop", List.of(l.loop()));
            if (l.exit() != null) refs.put(name + ".exit", List.of(l.exit()));
        });
        Set<String> shared = sharedTimelines(refs);
        if (!shared.isEmpty()) {
            LOG.warn("{}: {}: model {} unclipped: {} share a timeline (one glTF animation per action expected; "
                    + "ma.py canonicalize splits)", d.pack().id, d.file(), g.display().model(), shared);
        }
    }

    /** Actions on {@code "*"}, or on a clip another action plays with different windows (speed / reverse free). */
    static Set<String> sharedTimelines(Map<String, List<GunDef.Segment>> refs) {
        Map<String, String> byClip = new HashMap<>();
        Set<String> shared = new TreeSet<>();
        refs.forEach((action, segs) -> {
            for (GunDef.Segment s : segs) {
                String first = byClip.putIfAbsent(s.clip(), action);
                if (s.clip().equals("*")) {
                    shared.add(action);
                } else if (first != null && !windows(refs.get(first)).equals(windows(segs))) {
                    shared.add(first);
                    shared.add(action);
                }
            }
        });
        return shared;
    }

    private static List<List<Object>> windows(List<GunDef.Segment> segs) {
        return segs.stream().map(s -> List.<Object>of(s.clip(), s.start(), s.end())).toList();
    }

    /** Camera / round / shell nodes, magazine render per accepted magazine, reloadQuick. */
    private void parts(RawDef d, GunDef g, @Nullable Model info) {
        Set<String> nodes = info == null ? null : info.nodes;
        GunDef.Parts p = g.parts();
        if (p.camera() != null) {
            node(d, nodes, p.camera().node(), "camera.node");
        }
        p.roundNodes().keySet().forEach(n -> node(d, nodes, n, "roundNodes"));
        p.shellNodes().keySet().forEach(n -> node(d, nodes, n, "shellNodes"));
        p.jiggle().keySet().forEach(n -> node(d, nodes, n, "jiggle"));
        Set<ResourceLocation> accepted = new LinkedHashSet<>(acceptedMagazines(g));
        boolean coupled = false;
        for (ResourceLocation m : accepted) {
            coupled |= defs.get(m) instanceof MagazineDef md && md.coupled() > 1;
        }
        p.magazineRender().forEach((m, r) -> {
            String where = "magazineRender." + m;
            if (!accepted.contains(m)) {
                err(d, where + ": not an accepted magazine");
                return;
            }
            r.hide().forEach(n -> toggled(d, info, n, where + ".hide"));
            r.show().forEach(n -> toggled(d, info, n, where + ".show"));
        });
        if (g.animations().containsKey(GunAction.RELOAD_QUICK) && !coupled) {
            err(d, "animations.reloadQuick: no coupled magazine accepted");
        }
    }

    private void sound(RawDef d, String key, SoundSpec s) {
        Pack owner = owner(d.pack(), q -> q.sounds.containsKey(s.event()));
        if (owner == null) {
            err(d, "sounds." + key + ": event " + s.event() + " in no sounds.json");
            return;
        }
        ref(d, "sounds." + key, owner);
        if (owner.sounds.get(s.event()).get("sounds") instanceof JsonArray a) {
            for (JsonElement e : a) {
                String name;
                if (e.isJsonPrimitive()) {
                    name = e.getAsString();
                } else if (e instanceof JsonObject o && !"event".equals(str(o, "type")) && str(o, "name") != null) {
                    name = str(o, "name");
                } else {
                    continue;
                }
                String full = name.contains(":") ? name : "minecraft:" + name;
                if (!JsonIn.isRl(full + ".ogg")
                        || ownerOfAsset(owner, Ids.parse(full + ".ogg"), "sounds") == null) {
                    err(d, "sounds." + key + ": " + full + ".ogg missing");
                }
            }
        }
    }

    private void node(RawDef d, @Nullable Set<String> nodes, String n, String where) {
        if (nodes != null && !nodes.contains(n)) {
            err(d, where + ": node '" + n + "' not in model");
        }
    }

    /** Hidden / shown by scale => TRS node. */
    private void toggled(RawDef d, @Nullable Model info, String n, String where) {
        node(d, info == null ? null : info.nodes, n, where);
        if (info != null && info.fixed.contains(n)) {
            err(d, where + ": node '" + n + "' has a matrix (not posable; hide ignored) => TRS");
        }
    }

    /** Tag members: existence and requires checked per tag; feed kind and calibre here. */
    private void beltExit(RawDef d, GunDef.Accepts a) {
        Set<ResourceLocation> members = new LinkedHashSet<>();
        members(values(a), List.of(), members);
        for (ResourceLocation m : members) {
            if (defs.get(m) instanceof MagazineDef md && md.belt() != null && !md.belt().disintegrating()) {
                err(d, "feed.belt.accepts " + m + ": one-piece belt needs semantic role belt_exit");
            }
        }
    }

    private void magazineFeed(RawDef d, String key, GunDef.Accepts a, MagazineDef.Feed feed) {
        if (a.tag() != null) {
            Tag t = tags.get(a.tag());
            if (t == null) {
                err(d, "feed: tag #" + a.tag() + " missing");
                return;
            }
            ref(d, "feed tag #" + a.tag(), t.pack());
        }
        Set<ResourceLocation> members = new LinkedHashSet<>();
        members(values(a), List.of(), members);
        for (ResourceLocation m : members) {
            if (!(defs.get(m) instanceof MagazineDef md)) {
                err(d, "feed." + key + ".accepts " + m + ": no such magazine");
                continue;
            }
            if (md.feed() != feed) {
                err(d, "feed." + key + ".accepts " + m + ": magazine feed " + md.feed().key());
            }
            if (a.tag() == null) {
                ref(d, "feed", raw.get(m).pack());
            }
            reachableRound(d, md.calibre(), "feed." + key + ".accepts " + m);
        }
    }
}
