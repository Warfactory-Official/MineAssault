package com.wf.mineassault.pack;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.anim.PoseSets;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.anim.RigRole;
import com.wf.mineassault.anim.SemanticMount;
import com.wf.mineassault.anim.MotionRig;
import com.wf.mineassault.anim.MotionTargetRig;
import com.wf.mineassault.anim.MotionChannel;
import com.wf.mineassault.pack.PackLoader.Pack;
import com.wf.mineassault.pack.PackLoader.RawDef;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.Display;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.mineassault.pack.def.MotionDef;
import com.wf.mineassault.pack.def.RoundDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.wflib.ammo.AmmoVariant;
import com.wf.wflib.ammo.Calibre;
import com.wf.wflib.round.effect.ImpactTrigger;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import org.joml.Vector3f;

/** Cross-reference checks over schema-valid defs. A reference into another pack needs it in {@code requires}. */
final class Validator {
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};

    record Tag(Pack pack, String file, List<String> values) {
    }

    /** {@code texture}/{@code glow}: RL of the glTF base / emissive image ({@code glow} falls back). */
    private record Model(Set<String> nodes, Set<String> meshNodes, List<String> animations,
                         Map<String, Float> animationDurations, @Nullable String texture,
                         @Nullable String glow, List<String> files, Set<String> textureSlots,
                         @Nullable ModelAnchors anchors, @Nullable SemanticRig semantic,
                         @Nullable JsonObject legacySightMetadata, @Nullable MotionRig motionRig,
                         @Nullable MotionTargetRig motionTargets) {
    }

    static final List<String> SOCKETS = List.of("socket_muzzle", "socket_eject");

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
    private final Map<Pack, Set<String>> closures = new HashMap<>();
    private final List<Content.WflibRef> wflibRefs = new ArrayList<>();

    Validator(PackLoader loader, List<Pack> packs, Map<ResourceLocation, RawDef> raw,
              Map<ResourceLocation, Object> defs, Map<ResourceLocation, Tag> tags) {
        this.loader = loader;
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

    private void wflib(RawDef d, ResourceLocation id, boolean calibre, String msg) {
        wflibRefs.add(new Content.WflibRef(d.pack().id + ": " + d.file() + ": " + msg, id, calibre));
    }

    void run() {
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
                default -> throw new IllegalStateException(d.toString());
            }
        });
        validateMotionFamilies();
        semanticMagazineFits();
        semanticAttachmentFits();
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
            if (duration != null && motion.end() > duration + 1e-4F) {
                err(d, "end: " + motion.end() + " exceeds clip '" + motion.clip() + "' duration " + duration);
            }
        }
        if (info.motionRig == null) {
            err(d, "model: motion asset needs mineassaultMotionChannel metadata");
            return;
        }
        if (!info.motionRig.channels().containsKey(MotionChannel.WEAPON)) {
            err(d, "model: motion needs a weapon channel");
        }
        motionRigs.put(motion.id(), info.motionRig);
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
        for (Object value : defs.values()) {
            if (!(value instanceof GunDef gun) || gun.animationFamily() == null) continue;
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
                if (targets == null || targets.get(channel) == null) {
                    err(raw.get(gun.id()), "model: family inspection motion needs target channel " + channel.key());
                }
            }
        }
    }

    /** Manual half offsets have no meaning once both independent rigs define their seating frames. */
    private void semanticMagazineFits() {
        semanticRigs.forEach((id, gunRig) -> {
            if (!(defs.get(id) instanceof GunDef gun) || !gunRig.has(RigRole.MAG_SOCKET)) {
                return;
            }
            for (var entry : gun.parts().magazineRender().entrySet()) {
                if (SemanticMount.canSeat(gunRig, semanticRigs.get(entry.getKey()))
                        && !entry.getValue().transforms().isEmpty()) {
                    err(raw.get(id), "magazineRender." + entry.getKey()
                            + ".transforms: semantic MAG_SOCKET/MOUNT seating replaces manual offsets");
                }
            }
        });
    }

    /** Canonical parents and children must both resolve the slot and the attachment's MOUNT frame. */
    private void semanticAttachmentFits() {
        for (Object parent : defs.values()) {
            Map<Slot, GunDef.SlotDef> slots;
            SemanticRig parentRig;
            ResourceLocation parentId;
            if (parent instanceof GunDef gun) {
                slots = gun.slots();
                parentRig = gun.semanticRig();
                parentId = gun.id();
            } else if (parent instanceof AttachmentDef attachment) {
                slots = attachment.slots();
                parentRig = attachment.semanticRig();
                parentId = attachment.id();
            } else continue;
            if (parentRig == null) continue;
            RawDef source = raw.get(parentId);
            for (var slot : slots.entrySet()) {
                for (ResourceLocation childId : slot.getValue().accepts()) {
                    if (!(defs.get(childId) instanceof AttachmentDef child)) continue;
                    if (child.semanticRig() == null || !child.semanticRig().has(RigRole.MOUNT)) {
                        err(source, "slots." + slot.getKey().key() + ".accepts " + childId
                                + ": canonical assembly requires a semantic MOUNT frame on the attachment");
                    }
                }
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
        if (d.pack().anchors && !owner.anchors) {
            err(d, "model: owning pack " + owner.id + " must enable mineassault.anchors");
        }
        Model m = model(owner, owner.asset(model, ""), d);
        if (m == null) {
            return null;
        }
        for (String f : m.files) {
            if (!JsonIn.isRl(f) || !Files.isRegularFile(owner.asset(ResourceLocation.parse(f), ""))) {
                err(d, "model: file " + f + " missing");
            }
        }
        int[] texture = size(owner, m.texture), glow = size(owner, m.glow);
        for (Display.Skin s : disp.skins()) {
            skinImage(d, s, "texture", s.texture(), texture);
            if (s.glow() != null) {
                skinImage(d, s, "glow", s.glow(), glow);
            }
        }
        return m;
    }

    private void skinImage(RawDef d, Display.Skin s, String kind, ResourceLocation rl, @Nullable int[] expected) {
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
        Pack o = ownerOfAsset(from, ResourceLocation.parse(rl), "");
        return o == null ? null : png(o.asset(ResourceLocation.parse(rl), ""));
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
            JsonObject g = GlbJson.read(path);
            Set<String> nodes = new HashSet<>();
            Set<String> meshNodes = new HashSet<>();
            array(g, "nodes").forEach(n -> {
                String name = str(n, "name");
                if (name != null) {
                    nodes.add(name);
                    if (n instanceof JsonObject o && o.has("mesh")) {
                        meshNodes.add(name);
                    }
                }
            });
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
            Set<String> slots = new HashSet<>();
            for (JsonElement mat : array(g, "materials")) {
                JsonObject ex = obj(mat, "extras");
                String slot = ex == null ? null : str(ex, "textureSlot");
                if (slot != null) {
                    slots.add(slot);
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
            ModelAnchors anchors = owner.anchors ? ModelAnchors.readForPack(g) : null;
            if (SemanticRig.hasMetadata(g) && !owner.anchors) {
                throw new IllegalArgumentException("model has mineassaultRole metadata but pack lacks anchors opt-in");
            }
            if (hasInterfaceMetadataWithoutRole(g)) {
                throw new IllegalArgumentException("mineassaultInterface must be paired with mineassaultRole");
            }
            SemanticRig semantic = SemanticRig.hasMetadata(g) ? SemanticRig.read(g, anchors) : null;
            boolean hasMotionRig = MotionRig.hasMetadata(g);
            boolean hasMotionTargets = MotionTargetRig.hasMetadata(g);
            ModelAnchors motionFrames = anchors != null ? anchors
                    : hasMotionRig || hasMotionTargets ? ModelAnchors.readForPack(g) : null;
            MotionRig motionRig = hasMotionRig ? MotionRig.read(g, motionFrames) : null;
            MotionTargetRig motionTargetRig = hasMotionTargets ? MotionTargetRig.read(g, motionFrames) : null;
            boolean sightHints = SightHints.has(g);
            if (sightHints && !owner.anchors) {
                throw new IllegalArgumentException("mineassaultSight frames require mineassault.anchors opt-in");
            }
            if (semantic != null && sightHints) {
                throw new IllegalArgumentException("model declares both canonical optic interfaces and "
                        + "legacy extras.mineassaultSight hints");
            }
            m = new Model(nodes, meshNodes, anims, animationDurations, base, glow != null ? glow : base, files, slots, anchors, semantic,
                    sightHints ? g : null, motionRig, motionTargetRig);
        } catch (Exception e) {
            loader.problem(owner, "assets/" + owner.root.relativize(path), "invalid glTF: " + e);
            err(d, "model: unreadable");
        }
        models.put(path, m);
        return m;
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
        ResourceLocation model = v.look().model();
        if (model != null) {
            if (!model.getPath().endsWith(".gltf") && !model.getPath().endsWith(".glb")) {
                err(d, "look.model: " + model + " not a .gltf / .glb");
            } else {
                Pack owner = ownerOfAsset(d.pack(), model, "");
                if (owner == null) {
                    err(d, "look.model: " + model + " missing");
                } else {
                    ref(d, "look.model", owner);
                }
            }
        }
    }

    private void magazine(RawDef d, MagazineDef m, @Nullable Model info) {
        if (info != null && info.semantic != null) {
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

    /** Tag members expanded; duplicates dropped, first wins. */
    List<ResourceLocation> acceptedMagazines(GunDef g) {
        Set<ResourceLocation> out = new LinkedHashSet<>();
        members(values(accepts(g)), List.of(), out);
        return List.copyOf(out);
    }

    private static GunDef.Accepts accepts(GunDef g) {
        return g.feed() instanceof GunDef.Feed.Magazine m ? m.accepts() : ((GunDef.Feed.Belt) g.feed()).accepts();
    }

    private static List<String> values(GunDef.Accepts a) {
        return a.tag() != null ? List.of("#" + a.tag()) : a.ids().stream().map(Object::toString).toList();
    }

    /** Resolution only: missing tags and cycles skipped, reported by {@link #tag}. */
    private void members(List<String> values, List<ResourceLocation> stack, Set<ResourceLocation> out) {
        for (String v : values) {
            if (!v.startsWith("#")) {
                out.add(ResourceLocation.parse(v));
                continue;
            }
            ResourceLocation tid = ResourceLocation.parse(v.substring(1));
            Tag t = tags.get(tid);
            if (t != null && !stack.contains(tid)) {
                List<ResourceLocation> next = new ArrayList<>(stack);
                next.add(tid);
                members(t.values(), next, out);
            }
        }
    }

    /** Every tag once, referenced or not; problems charged to the tag's own pack. {@code stack}: path from it. */
    private void tag(Tag root, List<ResourceLocation> stack, Set<ResourceLocation> seen) {
        Tag t = tags.get(stack.getLast());
        boolean top = stack.size() == 1;
        for (String v : t.values()) {
            if (!v.startsWith("#")) {
                if (top) {
                    RawDef m = raw.get(ResourceLocation.parse(v));
                    if (!(m != null && defs.get(m.id()) instanceof MagazineDef)) {
                        tagErr(root, v + ": no such magazine");
                    } else if (unrequired(root.pack(), m.pack())) {
                        tagErr(root, v + ": references pack " + m.pack().id + " not in mineassault.requires");
                    }
                }
                continue;
            }
            ResourceLocation tid = ResourceLocation.parse(v.substring(1));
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
        if (m != null && m.legacySightMetadata != null) {
            try {
                if (a.sight() != null && a.sight().channelId() != null) {
                    throw new IllegalArgumentException("definition sight.channels cannot be combined with legacy hints");
                }
                SightHints.Result hints = SightHints.read(m.legacySightMetadata, m.anchors, a.sight());
                a = a.withSightHints(hints.primary(), hints.alternates(), m.anchors);
                defs.put(a.id(), a);
            } catch (RuntimeException e) {
                err(d, "legacy model sight hints: " + e.getMessage());
            }
        }
        if (m != null && m.semantic != null) {
            semanticRigs.put(d.id(), m.semantic);
            for (String message : RigValidator.attachment(a, m.semantic)) {
                err(d, "model " + a.display().model() + ": semantic rig: " + message);
            }
            a = a.withSemanticRig(m.semantic);
            defs.put(a.id(), a);
        }
        boolean full = d.pack().anchors && m != null && m.anchors != null
                && m.anchors.has("sight_eye") && a.sight() != null;
        boolean canonicalSight = m != null && m.semantic != null && a.sight() != null;
        if (a.sight() != null && a.sight().channelId() != null && (m == null || m.semantic == null)) {
            err(d, "sight.channels: channel IDs require a model with matching semantic optic interfaces");
        }
        if (d.pack().anchors && m != null && m.anchors != null) {
            defs.put(a.id(), a.withAnchors(m.anchors));
        }
        if (full && !canonicalSight) {
            requireAnchors(d, m.anchors, "sight_eye", "sight_lens", "mount_base");
            for (String name : List.of("sight_eye", "sight_lens", "mount_base")) {
                if (m.meshNodes.contains(name)) {
                    err(d, "model: anchor " + name + " carries a mesh");
                }
            }
            Vector3f eye = m.anchors.point("sight_eye");
            Vector3f lens = m.anchors.has("sight_lens") ? m.anchors.point("sight_lens") : null;
            if (lens != null) {
                axis(d, m.anchors, "sight_eye", lens.sub(eye), "sight lens");
            }
        }
        if (canonicalSight) {
            JsonObject rawSight = obj(d.json(), "sight");
            for (String field : List.of("aimNode", "lensNode", "height")) {
                if (rawSight != null && rawSight.has(field)) {
                    err(d, "sight." + field + ": physical geometry comes from semantic optic interfaces");
                }
            }
        }
        Set<String> nodes = m == null ? null : m.nodes;
        if (a.magnifier() != null && a.slot() != Slot.MAGNIFIER) {
            err(d, "magnifier: slot " + a.slot().key() + " (magnifier slot only)");
        }
        slots(d, a.slots(), nodes, Map.of());
        AttachmentDef.Sight s = a.sight();
        if (s == null) {
            return;
        }
        if (full && !canonicalSight) {
            JsonObject rawSight = obj(d.json(), "sight");
            for (String field : List.of("aimNode", "lensNode", "height")) {
                if (rawSight != null && rawSight.has(field)) {
                    err(d, "sight." + field + ": derived from baked anchors");
                }
            }
        }
        if (s.aimNode() != null) {
            node(d, nodes, s.aimNode(), "sight.aimNode");
        }
        if (s.lensNode() != null) {
            node(d, nodes, s.lensNode(), "sight.lensNode");
            if (m != null && m.nodes.contains(s.lensNode()) && !m.meshNodes.contains(s.lensNode())) {
                err(d, "sight.lensNode: node '" + s.lensNode() + "' has no mesh (window = its bounds)");
            }
        }
        png(d, s.reticle(), "sight.reticle");
        png(d, s.mask(), "sight.mask");
        for (int channel = 1; channel < a.sightCount(); channel++) {
            AttachmentDef.Sight alternate = a.sight(channel);
            String where = "sight.channels[" + channel + "]";
            if (alternate.channelId() != null) {
                png(d, alternate.reticle(), where + ".reticle");
                png(d, alternate.mask(), where + ".mask");
                continue;
            }
            node(d, nodes, alternate.aimNode(), where + ".aimNode");
            node(d, nodes, alternate.lensNode(), where + ".lensNode");
            if (m != null && !m.meshNodes.contains(alternate.lensNode())) {
                err(d, where + ".lensNode: node has no mesh");
            }
            png(d, alternate.reticle(), where + ".reticle");
            png(d, alternate.mask(), where + ".mask");
        }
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
     * Gun slots or an attachment's own ({@code rails} empty). Rail slots: rail declared, every accepted attachment has
     * a {@code mount} no longer than the rail; defaults on one rail fit side by side.
     */
    private void slots(RawDef d, Map<Slot, GunDef.SlotDef> slots, @Nullable Set<String> nodes,
                       Map<String, GunDef.Rail> rails) {
        Map<String, Float> defaultLength = new HashMap<>();
        slots.forEach((slot, sd) -> {
            String where = "slots." + slot.key();
            boolean semanticParent = defs.get(d.id()) instanceof GunDef semanticGun
                    && semanticGun.semanticRig() != null
                    || defs.get(d.id()) instanceof AttachmentDef semanticAttachment
                    && semanticAttachment.semanticRig() != null;
            if ((anchored(d) || semanticParent) && sd.height() != null) {
                err(d, where + ".height: derived from baked anchors");
            }
            if (semanticParent && sd.node() != null) {
                err(d, where + ".node: canonical placement uses a semantic mount_socket or rail interface");
            } else if (sd.node() != null) {
                node(d, nodes, sd.node(), where + ".node");
            }
            if (semanticParent && !identity(sd.transform())) {
                err(d, where + ".transform: canonical placement uses semantic mount frames");
            }
            GunDef.Rail rail = sd.rail() == null ? null : rails.get(sd.rail());
            if (sd.rail() != null && rail == null) {
                err(d, where + ".rail: no rail '" + sd.rail() + "'");
            }
            if (rail != null && sd.height() != null) {
                err(d, where + ".height: rail slot takes the rail's height");
            }
            for (ResourceLocation a : sd.accepts()) {
                if (!(defs.get(a) instanceof AttachmentDef ad)) {
                    err(d, where + ".accepts " + a + ": no such attachment");
                } else if (ad.slot() != slot) {
                    err(d, where + ".accepts " + a + ": attachment slot " + ad.slot().key());
                } else {
                    ref(d, where, raw.get(a).pack());
                    if (anchored(d) && (ad.sight() != null || !ad.slots().isEmpty())
                            && !raw.get(a).pack().anchors) {
                        err(d, where + ".accepts " + a + ": sight-bearing pack must enable anchors");
                    }
                    float railLength = rail == null ? 0 : semanticParent && defs.get(d.id()) instanceof GunDef parentGun
                            ? parentGun.railLengthMm(sd.rail()) : rail.length();
                    float footprint = ad.mountingFootprintMm();
                    if (rail != null && (footprint <= 0 || footprint > railLength)) {
                        err(d, where + ".accepts " + a + ": mount footprint " + footprint + " mm off rail "
                                + sd.rail() + " (" + railLength + " mm)");
                    }
                }
            }
            if (sd.defaultAttachment() != null && !sd.accepts().contains(sd.defaultAttachment())) {
                err(d, where + ".default: not in accepts");
            } else if (rail != null && sd.defaultAttachment() != null
                    && defs.get(sd.defaultAttachment()) instanceof AttachmentDef ad) {
                defaultLength.merge(sd.rail(), ad.mountingFootprintMm(), Float::sum);
            }
            sd.placement().forEach((a, pl) -> {
                if (semanticParent && (pl.node() != null || !identity(pl.transform())
                        || pl.aimNode() != null || pl.aimOffset() != null || pl.aimRotate() != null)) {
                    err(d, where + ".placement " + a
                            + ": node and manual transforms are replaced by semantic mount/sight frames");
                }
                if (!sd.accepts().contains(a)) {
                    err(d, where + ".placement " + a + ": not in accepts");
                }
                if (!semanticParent && pl.node() != null) {
                    node(d, nodes, pl.node(), where + ".placement." + a + ".node");
                }
                if (pl.aimNode() != null && defs.get(a) instanceof AttachmentDef ad) {
                    if (ad.sight() == null) {
                        err(d, where + ".placement." + a + ".aimNode: " + a + " has no sight");
                    } else {
                        node(d, nodesOf(ad), pl.aimNode(), where + ".placement." + a + ".aimNode");
                    }
                }
                pl.hide().forEach(n -> node(d, nodes, n, where + ".placement." + a + " hide/show"));
                pl.show().forEach(n -> node(d, nodes, n, where + ".placement." + a + " hide/show"));
            });
        });
        defaultLength.forEach((r, len) -> {
            float railLength = defs.get(d.id()) instanceof GunDef gun && gun.semanticRig() != null
                    ? gun.railLengthMm(r) : rails.get(r).length();
            if (len > railLength) {
                err(d, "slots: defaults on rail " + r + " need " + len + " mm, rail " + railLength);
            }
        });
    }

    private static boolean identity(com.wf.mineassault.pack.def.Transform transform) {
        return transform.translate().lengthSquared() <= 1e-10F && transform.rotate().lengthSquared() <= 1e-10F
                && Math.abs(transform.scale().x() - 1) <= 1e-5F
                && Math.abs(transform.scale().y() - 1) <= 1e-5F
                && Math.abs(transform.scale().z() - 1) <= 1e-5F;
    }

    /** A complete authored sight or gun frame set replaces manual sight placement. */
    private boolean anchored(RawDef d) {
        return switch (defs.get(d.id())) {
            case GunDef g -> g.semanticRig() != null || g.anchors() != null;
            case AttachmentDef a -> a.semanticRig() != null || a.anchors() != null && a.anchors().has("sight_eye");
            default -> false;
        };
    }

    private void gun(RawDef d, GunDef g, @Nullable Model info) {
        if (!g.operations().isEmpty() && (info == null || info.semantic == null)) {
            err(d, "operations: declared mechanical operations require a role-annotated model");
        }
        if (info != null && info.motionTargets != null) {
            motionTargets.put(g.display().model(), info.motionTargets);
        }
        if (info != null && info.semantic != null) {
            semanticRigs.put(d.id(), info.semantic);
            String modelPath = g.display().model().toString();
            RigValidator.gun(g, info.semantic, false).forEach(message ->
                    err(d, "model " + modelPath + ": semantic rig: " + message));
            g = g.withSemanticRig(info.semantic);
            defs.put(g.id(), g);
        }
        if (info != null && info.semantic != null
                && info.semantic.has(RigRole.BREECH) && info.semantic.has(RigRole.MUZZLE)
                && info.semantic.has(RigRole.SIGHT_REAR) && info.semantic.has(RigRole.SIGHT_FRONT)) {
            JsonObject rawGun = d.json().getAsJsonObject();
            JsonObject rawAds = obj(rawGun, "ads");
            for (String field : List.of("aimNode", "heightOverBore")) {
                if (rawAds != null && rawAds.has(field)) {
                    err(d, "ads." + field + ": derive sight geometry from semantic frames");
                }
            }
            JsonObject rawViewmodel = obj(rawGun, "viewmodel");
            if (rawViewmodel != null && rawViewmodel.has("aim")) {
                err(d, "viewmodel.aim: derive sight alignment from semantic frames");
            }
            if (info.semantic.has(RigRole.BUTT) && info.semantic.has(RigRole.CHEEK)) {
                JsonObject rawPose = obj(rawGun, "pose");
                JsonObject poseAds = rawPose == null ? null : obj(rawPose, "ads");
                if (poseAds != null && poseAds.has("eyeRelief")) {
                    err(d, "pose.ads.eyeRelief: derive eye relief from semantic contact frames");
                }
            }
        }
        if (d.pack().anchors && info != null && info.anchors != null
                && info.anchors.has("socket_butt") && info.anchors.has("socket_cheek")
                && info.anchors.has("sight_rear") && info.anchors.has("sight_front")
                && info.semantic == null) {
            JsonObject rawGun = d.json().getAsJsonObject();
            JsonObject rawAds = obj(rawGun, "ads");
            for (String field : List.of("aimNode", "heightOverBore")) {
                if (rawAds != null && rawAds.has(field)) {
                    err(d, "ads." + field + ": derived from baked anchors");
                }
            }
            JsonObject rawPose = obj(rawGun, "pose");
            JsonObject poseAds = rawPose == null ? null : obj(rawPose, "ads");
            if (poseAds != null && poseAds.has("eyeRelief")) {
                err(d, "pose.ads.eyeRelief: derived from baked anchors");
            }
            JsonObject rawViewmodel = obj(rawGun, "viewmodel");
            if (rawViewmodel != null && rawViewmodel.has("aim")) {
                err(d, "viewmodel.aim: derived from baked anchors");
            }
            JsonObject rawRails = obj(rawGun, "rails");
            if (rawRails != null) {
                rawRails.entrySet().forEach(en -> {
                    if (en.getValue() instanceof JsonObject rail && rail.has("height")) {
                        err(d, "rails." + en.getKey() + ".height: derived from baked anchors");
                    }
                });
            }
            {
                ModelAnchors anchors = info.anchors;
                requireAnchors(d, anchors, "socket_muzzle", "socket_breech", "sight_rear", "sight_front",
                        "socket_butt", "socket_cheek", "grip_r", "grip_l");
                for (String name : List.of("socket_muzzle", "socket_breech", "sight_rear", "sight_front",
                        "socket_butt", "socket_cheek", "grip_r", "grip_l", "socket_eject", "socket_mag")) {
                    if (info.meshNodes.contains(name)) {
                        err(d, "model: anchor " + name + " carries a mesh");
                    }
                }
                // An RPG-7 round leaves with its motor; there is no spent case or ejection port to author.
                if (!(g.feed() instanceof GunDef.Feed.Internal in
                        && in.calibres().stream().anyMatch(c -> c.toString().equals("wflib:rpg7")))) {
                    requireAnchors(d, anchors, "socket_eject");
                }
                if (!(g.feed() instanceof GunDef.Feed.Internal)) {
                    requireAnchors(d, anchors, "socket_mag");
                }
                if (anchors.has("socket_muzzle") && anchors.has("socket_breech")) {
                    axis(d, anchors, "socket_muzzle", anchors.point("socket_muzzle")
                            .sub(anchors.point("socket_breech")), "bore");
                }
                if (anchors.has("sight_rear") && anchors.has("sight_front")) {
                    axis(d, anchors, "sight_rear", anchors.point("sight_front")
                            .sub(anchors.point("sight_rear")), "iron sight");
                }
                defs.put(g.id(), g.withAnchors(anchors));
            }
        }
        switch (g.feed()) {
            case GunDef.Feed.Internal in -> in.calibres()
                    .forEach(c -> reachableRound(d, c, "feed.internal calibre " + c));
            case GunDef.Feed.Magazine m -> magazineFeed(d, "magazine", m.accepts(), MagazineDef.Feed.BOX);
            case GunDef.Feed.Belt b -> magazineFeed(d, "belt", b.accepts(), MagazineDef.Feed.BELT);
        }
        if (!PoseSets.IDS.contains(g.poseSet())) {
            ResourceLocation poseSet = g.poseSet();
            Pack owner = owner(d.pack(), p -> p.poses.containsKey(poseSet));
            if (owner == null) {
                err(d, "thirdPerson.animation: no pose set " + g.poseSet() + " (assets/" + g.poseSet().getNamespace()
                        + "/" + PackLoader.POSES + "/" + g.poseSet().getPath() + ".json)");
            }
            ref(d, "thirdPerson.animation", owner);
        }
        Set<String> nodes = info == null ? null : info.nodes;
        if (info != null) {
            for (String n : SOCKETS) {
                if (info.meshNodes.contains(n)) {
                    err(d, "model: socket node '" + n + "' carries a mesh (drawn)");
                }
            }
            if (g.flash() != GunDef.Flash.NONE && !info.nodes.contains(SOCKETS.getFirst())) {
                err(d, "flash " + g.flash().key() + ": model has no node " + SOCKETS.getFirst());
            }
        }
        for (String n : g.hide()) {
            node(d, nodes, n, "hide");
        }
        parts(d, g, info);
        if (g.ads().aimNode() != null) {
            node(d, nodes, g.ads().aimNode(), "ads.aimNode");
        }
        if (g.pose().hipGripNode() != null) {
            node(d, nodes, g.pose().hipGripNode(), "pose.hip.gripNode");
        }
        for (var railEntry : g.rails().entrySet()) {
            String name = railEntry.getKey();
            GunDef.Rail rail = railEntry.getValue();
            if (g.semanticRig() == null) {
                if (rail.start() == null) err(d, "rails." + name + ".start: required for legacy rail geometry");
                else node(d, nodes, rail.start(), "rails." + name + ".start");
                if (rail.end() == null) err(d, "rails." + name + ".end: required for legacy rail geometry");
                else node(d, nodes, rail.end(), "rails." + name + ".end");
                if (rail.length() <= 0) err(d, "rails." + name + ".length: legacy rail needs a positive length");
            } else {
                JsonObject rawGun = obj(d.json(), "rails");
                JsonObject rawRail = rawGun != null && rawGun.get(name) instanceof JsonObject value ? value : null;
                if (rawRail != null && (rawRail.has("start") || rawRail.has("end") || rawRail.has("length")
                        || rawRail.has("height"))) {
                    err(d, "rails." + name
                            + ": start/end/length/height are legacy fields; semantic rail frames define geometry");
                }
            }
        }
        slots(d, g.slots(), nodes, g.rails());
        if (!g.animations().isEmpty() && info == null) {
            err(d, "animations: animations without model");
        }
        for (Map.Entry<GunAction, List<GunDef.Segment>> en : g.animations().entrySet()) {
            List<GunDef.Segment> segs = en.getValue();
            for (int i = 0; i < segs.size(); i++) {
                String clip = segs.get(i).clip();
                if (info != null && !clip.equals("*") && !info.animations.contains(clip)) {
                    err(d, "animations." + en.getKey().key() + "[" + i + "]: clip '" + clip + "' not in model "
                            + info.animations);
                }
            }
        }
        g.sprint().nodes().forEach(n -> node(d, nodes, n, "animations.sprint.nodes"));
        g.sounds().forEach((k, s) -> sound(d, k, s));
    }

    /** Camera / round / shell nodes, magazine render per accepted magazine, texture slots, reloadQuick. */
    private void parts(RawDef d, GunDef g, @Nullable Model info) {
        Set<String> nodes = info == null ? null : info.nodes;
        GunDef.Parts p = g.parts();
        if (p.camera() != null) {
            node(d, nodes, p.camera().node(), "camera.node");
        }
        p.roundNodes().keySet().forEach(n -> node(d, nodes, n, "roundNodes"));
        p.shellNodes().keySet().forEach(n -> node(d, nodes, n, "shellNodes"));
        Set<ResourceLocation> accepted = g.feed() instanceof GunDef.Feed.Internal ? Set.of()
                : new LinkedHashSet<>(acceptedMagazines(g));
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
            r.hide().forEach(n -> node(d, nodes, n, where + ".hide"));
            r.show().forEach(n -> node(d, nodes, n, where + ".show"));
            if (defs.get(m) instanceof MagazineDef md && md.display().model() != null && nodes != null
                    && !nodes.contains("ammoModel")
                    && !(semanticRigs.get(g.id()) != null
                            && semanticRigs.get(g.id()).has(RigRole.MAG_SOCKET))) {
                err(d, where + ": magazine model drawn at ammoModel, not in gun model");
            }
            if (defs.get(m) instanceof MagazineDef md && !r.transforms().isEmpty()) {
                if (md.display().model() == null) {
                    err(d, where + ".transforms: magazine has no model");
                }
                if (r.transforms().size() != md.coupled()) {
                    err(d, where + ".transforms: " + r.transforms().size() + " for coupled " + md.coupled());
                }
            }
        });
        if (g.animations().containsKey(GunAction.RELOAD_QUICK) && !coupled) {
            err(d, "animations.reloadQuick: no coupled magazine accepted");
        }
        if (info != null) {
            for (String slot : info.textureSlots) {
                if (!GunDef.TEXTURE_SLOTS.contains(slot)) {
                    err(d, "model: texture slot '" + slot + "' unknown, bound " + GunDef.TEXTURE_SLOTS);
                }
            }
        }
    }

    private void sound(RawDef d, String key, GunDef.Sound s) {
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
                        || ownerOfAsset(owner, ResourceLocation.parse(full + ".ogg"), "sounds") == null) {
                    err(d, "sounds." + key + ": " + full + ".ogg missing");
                }
            }
        }
    }

    /** Attachment model nodes; null: no model, or missing / unreadable (reported on the attachment). */
    @Nullable
    private Set<String> nodesOf(AttachmentDef a) {
        ResourceLocation model = a.display().model();
        RawDef r = raw.get(a.id());
        Pack owner = model == null ? null : ownerOfAsset(r.pack(), model, "");
        Model m = owner == null ? null : model(owner, owner.asset(model, ""), r);
        return m == null ? null : m.nodes;
    }

    private void node(RawDef d, @Nullable Set<String> nodes, String n, String where) {
        if (nodes != null && !nodes.contains(n)) {
            err(d, where + ": node '" + n + "' not in model");
        }
    }

    private void requireAnchors(RawDef d, ModelAnchors anchors, String... names) {
        for (String name : names) {
            if (!anchors.has(name)) {
                err(d, "model: missing baked anchor " + name);
            } else {
                float det = anchors.require(name).determinant3x3();
                if (!Float.isFinite(det) || Math.abs(det) < 1e-8F) {
                    err(d, "model: anchor " + name + " has a degenerate frame");
                }
            }
        }
    }

    /** The authored -Z axis must agree with the independently positioned second anchor. */
    private void axis(RawDef d, ModelAnchors anchors, String name, Vector3f toward, String where) {
        if (toward.lengthSquared() < 1e-8F) {
            err(d, "model: " + where + " anchors coincide");
            return;
        }
        Vector3f forward = anchors.require(name).transformDirection(new Vector3f(0, 0, -1)).normalize();
        if (forward.dot(toward.normalize()) < 0.98F) {
            err(d, "model: " + name + " -Z does not point along " + where);
        }
    }

    /** Tag members: existence and requires checked per tag; feed kind and calibre here. */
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
                if (a.tag() == null) {
                    err(d, "feed." + key + ".accepts " + m + ": no such magazine");
                }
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
