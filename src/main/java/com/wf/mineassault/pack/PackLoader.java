package com.wf.mineassault.pack;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.logging.LogUtils;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.aim.RecoilPhysics;
import com.wf.mineassault.anim.PoseSets;
import com.wf.mineassault.pack.JsonIn.JsonObjectReader;
import com.wf.mineassault.pack.JsonIn.Sink;
import com.wf.mineassault.pack.api.feature.FeatureConfig;
import com.wf.mineassault.pack.def.*;
import com.wf.wflib.ammo.api.Ammo;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.ammo.api.Calibre;
import com.wf.wflib.ammo.api.CalibreKind;
import com.wf.wflib.ammo.api.Casing;
import com.wf.wflib.audio.api.SoundSpec;
import com.wf.wflib.core.api.WFLibContent;
import com.wf.wflib.core.api.WFSystems;
import com.wf.wflib.packs.api.PackException;
import com.wf.wflib.packs.api.PackHost;
import com.wf.wflib.round.api.ImpactEffects;
import com.wf.wflib.round.api.KineticPresets;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Stream;
import com.wf.wflib.platform.ids.Ids;

/** Def schemas of the packs a {@link PackHost} found (envelope, ids, hashes validated there); problems of one stage across all packs => one {@link PackException}. */
public final class PackLoader {
    private static final Logger LOG = LogUtils.getLogger();
    static final List<String> TYPES = List.of("calibres", "rounds", "magazines", "guns", "attachments", "motions",
            "grenades", "armor", "backpacks", "families", "recoils");
    static final String POSES = "animations";
    /** Def types registered into WFLib ammo, not as items. */
    static final Set<String> ITEMLESS = Set.of("calibres", "rounds", "motions", "families", "recoils");

    private final List<String> problems = new ArrayList<>();
    private final List<Pack> packs = new ArrayList<>();
    private final Predicate<String> isModId;
    private final Predicate<String> systemOn;

    private PackLoader(Predicate<String> isModId, Predicate<String> systemOn) {
        this.isModId = isModId;
        this.systemOn = systemOn;
    }

    /** {@code isModId}: def namespaces it accepts, other than a jar pack's own mod id => load error. */
    public static Content load(List<com.wf.wflib.packs.api.Pack> found, Predicate<String> isModId) {
        return load(found, isModId, system -> true);
    }

    /**
     * {@code systemOn}: MineAssault system id -> on. Defs of an off system (grenades: {@code grenade}, guns with
     * {@code guided}: {@code guided}) skipped, one warning per pack. No packs => {@link Content#EMPTY}. Call inside
     * {@link PackHost#scan}: zip packs are unreadable after it.
     */
    public static Content load(List<com.wf.wflib.packs.api.Pack> found, Predicate<String> isModId,
                               Predicate<String> systemOn) {
        return found.isEmpty() ? Content.EMPTY : new PackLoader(isModId, systemOn).run(found);
    }

    /**
     * Unknown {@code explosive.warhead}, {@code explode} effect or grenade warhead => throws. Call after common setup: warheads
     * register until then.
     */
    public static void checkWarheads(Content c, Predicate<ResourceLocation> exists) {
        List<String> problems = new ArrayList<>();
        for (ContentPack p : c.packs()) {
            for (ResourceLocation id : p.defs()) {
                GrenadeDef g = c.grenades().get(id);
                if (g != null && !exists.test(g.warhead())) {
                    problems.add(p.id() + ": mineassault/" + id.getNamespace() + "/grenades/" + id.getPath()
                            + ".json: warhead: warhead " + g.warhead() + " unknown");
                }
                RoundDef r = c.rounds().get(id);
                if (r == null || !r.adds()) {
                    continue;
                }
                String file = p.id() + ": mineassault/" + id.getNamespace() + "/rounds/" + id.getPath() + ".json: ";
                AmmoVariant v = r.variant();
                if (v.explosive() != null && !exists.test(v.explosive().warhead())) {
                    problems.add(file + "explosive.warhead: warhead " + v.explosive().warhead() + " unknown");
                }
                for (int k = 0; k < v.effects().size(); k++) {
                    AmmoVariant.Effect e = v.effects().get(k);
                    ResourceLocation w = e.id().equals(ImpactEffects.EXPLODE) && e.params().get("warhead")
                            instanceof JsonPrimitive j ? Ids.tryParse(j.getAsString()) : null;
                    if (w != null && !exists.test(w)) {
                        problems.add(file + "effects[" + k + "].warhead: warhead " + w + " unknown");
                    }
                }
            }
        }
        if (!problems.isEmpty()) {
            throw MineAssault.packs().failure(problems);
        }
    }

    /**
     * {@code delivery.missile} preset / inline warhead + model, {@code spent} item unknown => throws. Call after common
     * setup (warheads, other mods' items).
     */
    public static void checkLaunchers(Content c, Predicate<ResourceLocation> presets, Predicate<ResourceLocation> warheads,
                                      Predicate<ResourceLocation> models, Predicate<ResourceLocation> items) {
        List<String> problems = new ArrayList<>();
        for (ContentPack p : c.packs()) {
            for (ResourceLocation id : p.defs()) {
                GunDef g = c.guns().get(id);
                if (g == null) {
                    continue;
                }
                String file = p.id() + ": mineassault/" + id.getNamespace() + "/guns/" + id.getPath() + ".json: ";
                switch (g.guided() == null ? null : g.guided().missile()) {
                    case GuidedDef.Preset pr when !presets.test(pr.id()) ->
                            problems.add(file + "delivery.missile: WFLib missile preset " + pr.id() + " unknown");
                    case GuidedDef.Inline in -> {
                        if (!warheads.test(in.warhead())) {
                            problems.add(file + "delivery.missile.warhead: warhead " + in.warhead() + " unknown");
                        }
                        if (!models.test(in.model())) {
                            problems.add(file + "delivery.missile.model: WFLib missile model " + in.model() + " unknown");
                        }
                    }
                    case null, default -> {
                    }
                }
                if (g.disposable() != null && g.disposable().spent() != null && !items.test(g.disposable().spent())) {
                    problems.add(file + "spent: item " + g.disposable().spent() + " unknown");
                }
                features(problems, file, g.mechanics().features());
            }
            for (ResourceLocation id : p.defs()) {
                ArmorDef a = c.armor().get(id);
                if (a != null) {
                    String file = p.id() + ": mineassault/" + id.getNamespace() + "/armor/" + id.getPath() + ".json: ";
                    features(problems, file, a.features());
                    if (a.set() != null) {
                        features(problems, file + "set.", a.set().features());
                    }
                    ArmorFeatures.check(problems, file, a);
                }
            }
        }
        if (!problems.isEmpty()) {
            throw MineAssault.packs().failure(problems);
        }
    }

    private static void features(List<String> problems, String file, Map<ResourceLocation, FeatureConfig> features) {
        features.values().forEach(f -> {
            if (f.error() != null) {
                problems.add(file + "features." + f.id() + ": " + f.error());
            }
        });
    }

    /** Installed pack during load. */
    static final class Pack {
        final com.wf.wflib.packs.api.Pack found;
        final Path root;
        String tab = "";
        final List<RawDef> defs = new ArrayList<>();
        final List<RawDef> tags = new ArrayList<>();
        final Map<ResourceLocation, JsonObject> sounds = new HashMap<>();
        final Set<String> lang = new HashSet<>();
        final Map<ResourceLocation, RawPose> poses = new LinkedHashMap<>();
        final String id;
        final String mod;
        final List<String> requires;

        Pack(com.wf.wflib.packs.api.Pack found) {
            this.found = found;
            this.root = found.root();
            this.id = found.id();
            this.mod = found.mod();
            this.requires = found.requires();
        }

        Path asset(ResourceLocation rl, String kind) {
            return root.resolve("assets").resolve(rl.getNamespace()).resolve(kind.isEmpty() ? rl.getPath()
                    : kind + "/" + rl.getPath());
        }
    }

    /** {@code type}: "tags", "poses" or a {@link #TYPES} entry. */
    record RawDef(Pack pack, String type, ResourceLocation id, String file, JsonElement json) {
    }

    record RawPose(Pack pack, ResourceLocation id, String file, PoseFile pose) {
    }

    Sink sink(Pack p, String file) {
        return (path, msg) -> problems.add(p.id + ": " + file + (path.isEmpty() ? "" : ": " + path) + ": " + msg);
    }

    private static void skip(Pack p, RawDef d, String system, Map<String, Integer> skipped) {
        p.defs.remove(d);
        skipped.merge(MineAssault.MOD_ID + ":" + system, 1, Integer::sum);
    }

    void problem(Pack p, String file, String msg) {
        problems.add(p.id + ": " + file + ": " + msg);
    }

    private void check() {
        if (!problems.isEmpty()) {
            throw MineAssault.packs().failure(problems);
        }
    }

    private Content run(List<com.wf.wflib.packs.api.Pack> found) {
        for (com.wf.wflib.packs.api.Pack f : found) {
            packs.add(new Pack(f));
        }
        for (Pack p : packs) {
            read(p);
        }
        check();
        Map<ResourceLocation, RawPose> poseSets = new LinkedHashMap<>();
        for (Pack p : packs) {
            for (RawPose d : p.poses.values()) {
                RawPose prev = poseSets.putIfAbsent(d.id, d);
                if (prev != null) {
                    problem(p, d.file, "pose set " + d.id + " also in " + prev.pack.id);
                }
            }
        }
        // Schema.
        Map<ResourceLocation, RawDef> raw = new LinkedHashMap<>();
        Map<ResourceLocation, Object> parsed = new LinkedHashMap<>();
        Map<ResourceLocation, Boolean> coop = new HashMap<>();
        Map<ResourceLocation, Maintenance.Authored> upkeep = new HashMap<>();
        for (Pack p : packs) {
            Map<String, Integer> skipped = new TreeMap<>();
            for (RawDef d : List.copyOf(p.defs)) {
                if (d.type.equals("grenades") && !systemOn.test("grenade")) {
                    skip(p, d, "grenade", skipped);
                    continue;
                }
                RawDef prev = raw.putIfAbsent(d.id, d);
                if (prev != null) {
                    problem(p, d.file, "id " + d.id + " also defined as " + prev.type + " in " + prev.pack.id);
                    continue;
                }
                Sink s = sink(p, d.file);
                switch (d.type) {
                    case "calibres" -> putParsed(parsed, d.id, DefParser.calibre(d.id, d.json, s));
                    case "rounds" -> putParsed(parsed, d.id, DefParser.round(d.id, d.json, s));
                    case "magazines" -> parsed.put(d.id, DefParser.magazine(d.id, d.json, s));
                    case "attachments" -> parsed.put(d.id, DefParser.attachment(d.id, d.json, s));
                    case "guns" -> {
                        DefParser.ParsedGun g = DefParser.gun(d.id, d.json, s);
                        if (g.def().guided() != null && !systemOn.test("guided")) {
                            raw.remove(d.id);
                            skip(p, d, "guided", skipped);
                            continue;
                        }
                        parsed.put(d.id, g.def());
                        if (g.coopReload() != null) {
                            coop.put(d.id, g.coopReload());
                        }
                        upkeep.put(d.id, g.maintenance());
                    }
                    case "families" -> parsed.put(d.id, DefParser.family(d.id, d.json, s));
                    case "motions" -> parsed.put(d.id, DefParser.motion(d.id, d.json, s));
                    case "recoils" -> parsed.put(d.id, DefParser.recoilDef(d.id, d.json, s));
                    case "grenades" -> parsed.put(d.id, DefParser.grenade(d.id, d.json, s));
                    case "armor" -> parsed.put(d.id, DefParser.armor(d.id, d.json, s));
                    case "backpacks" -> parsed.put(d.id, DefParser.backpack(d.id, d.json, s));
                    default -> throw new IllegalStateException(d.type);
                }
                String key = "item." + d.id.getNamespace() + "." + d.id.getPath().replace('/', '.');
                if (!ITEMLESS.contains(d.type) && packs.stream().noneMatch(q -> q.lang.contains(key))) {
                    problem(p, d.file, "lang key " + key + " missing");
                }
            }
            if (!skipped.isEmpty()) {
                LOG.warn("Pack {}: defs of off systems skipped {}", p.id, skipped);
            }
        }
        Map<ResourceLocation, Validator.Tag> tags = new LinkedHashMap<>();
        for (Pack p : packs) {
            for (RawDef t : p.tags) {
                Validator.Tag prev = tags.get(t.id);
                if (prev != null) {
                    problem(p, t.file, "tag " + t.id + " also defined in " + prev.pack().id);
                    continue;
                }
                tags.put(t.id, new Validator.Tag(p, t.file, DefParser.tag(t.json, sink(p, t.file))));
            }
        }
        check();
        // Cross-references.
        Validator v = new Validator(this, packs, raw, parsed, tags, upkeep);
        v.run();
        check();
        return build(parsed, coop, upkeep, v, poseSets);
    }

    /** Sounds per variant over every def naming it, load order; per key the first pack wins. */
    static Map<ResourceLocation, Map<String, SoundSpec>> roundSounds(Map<ResourceLocation, RoundDef> rounds) {
        Map<ResourceLocation, Map<String, SoundSpec>> out = new LinkedHashMap<>();
        rounds.values().forEach(r -> {
            Map<String, SoundSpec> m = out.computeIfAbsent(r.ref(), k -> new LinkedHashMap<>());
            r.sounds().forEach(m::putIfAbsent);
        });
        out.replaceAll((k, v) -> Map.copyOf(v));
        return Collections.unmodifiableMap(out);
    }

    /** Null (schema error, reported) => absent. */
    private static void putParsed(Map<ResourceLocation, Object> parsed, ResourceLocation id, @Nullable Object d) {
        if (d != null) {
            parsed.put(id, d);
        }
    }

    private Content build(Map<ResourceLocation, Object> parsed, Map<ResourceLocation, Boolean> coop,
                          Map<ResourceLocation, Maintenance.Authored> upkeep, Validator v,
                          Map<ResourceLocation, RawPose> poseSets) {
        Map<ResourceLocation, Calibre> calibres = new LinkedHashMap<>();
        Map<ResourceLocation, RoundDef> rounds = new LinkedHashMap<>();
        Map<ResourceLocation, MagazineDef> mags = new LinkedHashMap<>();
        Map<ResourceLocation, GunDef> guns = new LinkedHashMap<>();
        Map<ResourceLocation, AttachmentDef> atts = new LinkedHashMap<>();
        Map<ResourceLocation, MotionDef> motions = new LinkedHashMap<>();
        Map<ResourceLocation, GrenadeDef> grenades = new LinkedHashMap<>();
        Map<ResourceLocation, ArmorDef> armor = new LinkedHashMap<>();
        Map<ResourceLocation, BackpackDef> backpacks = new LinkedHashMap<>();
        Map<ResourceLocation, FamilyDef> families = new LinkedHashMap<>();
        Map<ResourceLocation, FamilyDef> familyOf = new HashMap<>();
        Map<ResourceLocation, RecoilDef> recoils = new LinkedHashMap<>();
        parsed.forEach((id, d) -> {
            switch (d) {
                case Calibre c -> calibres.put(id, c);
                case RoundDef r -> rounds.put(id, r);
                case MagazineDef m -> mags.put(id, m);
                case AttachmentDef a -> atts.put(id, a);
                case MotionDef m -> motions.put(id, m);
                case GrenadeDef g -> grenades.put(id, g);
                case ArmorDef a -> armor.put(id, a.resolved(v::resolve));
                case BackpackDef b -> backpacks.put(id, b.resolved(v::resolve));
                case RecoilDef r -> recoils.put(id, r);
                case FamilyDef f -> {
                    families.put(id, f);
                    f.members().forEach(m -> familyOf.put(m, f));
                }
                case GunDef g -> {
                }
                default -> throw new IllegalStateException(d.toString());
            }
        });
        Set<ResourceLocation> defaultCoop = new LinkedHashSet<>();
        parsed.forEach((id, d) -> {
            if (d instanceof GunDef g) {
                List<ResourceLocation> magazines = v.acceptedMagazines(g);
                Boolean explicit = coop.get(id);
                if (explicit == null) {
                    defaultCoop.add(id);
                }
                FamilyDef f = familyOf.get(id);
                ResourceLocation calibre = g.feed() instanceof GunDef.Feed.Internal in ? in.calibres().getFirst()
                        : magazines.isEmpty() ? null : mags.get(magazines.getFirst()).calibre();
                Maintenance m = Maintenance.resolve(g, f == null ? id : f.id(), f == null ? null : f.name(),
                        f == null ? Maintenance.Authored.NONE : f.maintenance(), upkeep.get(id), calibre);
                guns.put(id, g.resolved(magazines, explicit != null && explicit).withMaintenance(m));
            }
        });
        List<ContentPack> out = new ArrayList<>();
        for (Pack p : packs) {
            out.add(new ContentPack(p.found, p.tab, p.defs.stream().map(RawDef::id).toList()));
        }
        return new Content(List.copyOf(out), Collections.unmodifiableMap(calibres), Collections.unmodifiableMap(rounds),
                roundSounds(rounds), Collections.unmodifiableMap(mags),
                Collections.unmodifiableMap(guns), Collections.unmodifiableMap(atts),
                Collections.unmodifiableMap(grenades), Collections.unmodifiableMap(armor), Collections.unmodifiableMap(backpacks),
                Collections.unmodifiableMap(families), Collections.unmodifiableMap(poseSets(poseSets)), v.semanticRigs(),
                Collections.unmodifiableMap(motions), v.motionRigs(), v.motionTargets(), v.skeletons(),
                new Content.Unlinked(v.wflibRefs(), Collections.unmodifiableSet(defaultCoop),
                        Collections.unmodifiableMap(recoils)));
    }

    /**
     * After every mod's WFLib ammo registration (item {@code RegisterEvent}, {@link WFLibContent#freeze}): WFLib references
     * resolve (else {@link PackException}, one entry per def file), default {@code coopReload}. Linked content => {@link IllegalStateException}.
     */
    public static Content link(Content c) {
        if (c.unlinked() == null) {
            throw new IllegalStateException("content already linked");
        }
        List<String> problems = new ArrayList<>();
        for (Content.WflibRef r : c.unlinked().refs()) {
            if ((r.calibre() ? Ammo.calibre(r.id()) : Ammo.variant(r.id())) == null) {
                problems.add(r.problem());
            }
        }
        ArmorFeatures.checkSets(c.armor(), problems);
        if (!problems.isEmpty()) {
            throw MineAssault.packs().failure(problems);
        }
        c.semanticRigs().forEach((id, rig) -> {
            GunDef gun = c.guns().get(id);
            if (gun != null) {
                String pack = c.packs().stream().filter(p -> p.defs().contains(id)).map(ContentPack::id)
                        .findFirst().orElseThrow();
                RigValidator.gun(gun, rig, ejectsCases(gun, c)).forEach(message -> problems.add(pack + ": gun " + id
                        + " model " + gun.display().model() + ": semantic rig: " + message));
                if (rig.has(RigRole.MAG_SOCKET)) {
                    for (ResourceLocation magazineId : gun.magazines()) {
                        MagazineDef magazine = c.magazines().get(magazineId);
                        if (magazine != null && magazine.display().model() != null
                                && !SemanticMount.canSeat(rig, c.semanticRigs().get(magazineId))) {
                            problems.add(pack + ": gun " + id + " accepts magazine " + magazineId
                                    + ": its model has no semantic mount frame for MAG_SOCKET seating");
                        }
                    }
                }
            }
        });
        if (!problems.isEmpty()) {
            throw MineAssault.packs().failure(problems);
        }
        c.guns().forEach((id, g) -> recoilCharacter(g, c, problems));
        c.attachments().forEach((id, a) -> {
            if (a.weapon() != null) recoilCharacter(a.weapon(), c, problems);
        });
        if (!problems.isEmpty()) {
            throw MineAssault.packs().failure(problems);
        }
        Map<ResourceLocation, GunDef> guns = new LinkedHashMap<>();
        c.guns().forEach((id, g) -> guns.put(id, recoil(MotionResolver.withFamilyMotions(c.motions(),
                c.unlinked().defaultCoop().contains(id)
                        ? g.resolved(g.magazines(), defaultCoop(g, g.magazines(), c.rounds(), c.magazines())) : g,
                proceduralSelector(c, id)), c)));
        Map<ResourceLocation, AttachmentDef> attachments = new LinkedHashMap<>();
        c.attachments().forEach((id, a) -> attachments.put(id, a.weapon() == null ? a
                : a.withWeapon(recoil(MotionResolver.withFamilyMotions(c.motions(), a.weapon(), false), c, a.massKg()))));
        return new Content(c.packs(), c.calibres(), c.rounds(), c.roundSounds(), c.magazines(),
                Collections.unmodifiableMap(guns), Collections.unmodifiableMap(attachments), c.grenades(), c.armor(),
                c.backpacks(), c.families(), c.poseSets(), c.semanticRigs(),
                c.motions(),
                c.motionRigs(), c.motionTargets(), c.skeletons(), null);
    }

    private static void recoilCharacter(GunDef g, Content c, List<String> problems) {
        ResourceLocation ch = g.recoil().physics().character();
        if (ch != null && !c.unlinked().recoils().containsKey(ch)) {
            problems.add("gun " + g.id() + ": recoil.character " + ch + " is not a recoils def");
        }
    }

    /** {@link RecoilPhysics#link} on the default variant of the gun's first calibre. */
    private static boolean proceduralSelector(Content c, ResourceLocation id) {
        SemanticRig rig = c.semanticRigs().get(id);
        return rig != null && rig.selector() != null;
    }

    private static GunDef recoil(GunDef g, Content c) {
        return recoil(g, c, Float.NaN);
    }

    /** {@code mountKg} non-NaN => underbarrel weapon of that mount ({@link RecoilPhysics#linkUnder}). */
    private static GunDef recoil(GunDef g, Content c, float mountKg) {
        ResourceLocation calibre = g.feed() instanceof GunDef.Feed.Internal in ? in.calibres().getFirst()
                : g.magazines().isEmpty() ? null : c.magazines().get(g.magazines().getFirst()).calibre();
        AmmoVariant v = calibre == null || Ammo.calibre(calibre) == null ? null : Ammo.defaultVariant(calibre);
        RecoilPhysics.Shot ref = v == null ? null
                : RecoilPhysics.shot(g, Round.of(c, v), KineticPresets.get(v.id()), g.velocityFactor());
        ResourceLocation ch = g.recoil().physics().character();
        RecoilDef character = ch == null ? null : c.unlinked().recoils().get(ch);
        return g.withRecoil(Float.isNaN(mountKg) ? RecoilPhysics.link(g, ref, character)
                : RecoilPhysics.linkUnder(g, mountKg, ref, character));
    }

    /** WFLib and pack calibres are both available after registration, before content is linked. */
    static boolean ejectsCases(GunDef gun, Content content) {
        Set<ResourceLocation> calibres = new HashSet<>();
        if (gun.feed() instanceof GunDef.Feed.Internal in) {
            calibres.addAll(in.calibres());
        } else {
            for (ResourceLocation id : gun.magazines()) {
                MagazineDef mag = content.magazines().get(id);
                if (mag != null) {
                    calibres.add(mag.calibre());
                }
            }
        }
        for (ResourceLocation id : calibres) {
            Calibre calibre = content.calibres().get(id);
            if (calibre == null) {
                calibre = Ammo.calibre(id);
            }
            if (calibre != null && calibre.casing() != Casing.NONE) {
                return true;
            }
        }
        return false;
    }

    private static Map<ResourceLocation, PoseFile> poseSets(Map<ResourceLocation, RawPose> raw) {
        Map<ResourceLocation, PoseFile> out = new LinkedHashMap<>();
        raw.forEach((id, d) -> out.put(id, d.pose));
        return out;
    }

    /** Belt feed, or every accepted calibre explosive: launcher by its default variant, others by all. */
    static boolean defaultCoop(GunDef g, List<ResourceLocation> magazines, Map<ResourceLocation, RoundDef> rounds,
                               Map<ResourceLocation, MagazineDef> mags) {
        if (g.disposable() != null) {
            return false;
        }
        if (g.feed() instanceof GunDef.Feed.Belt) {
            return true;
        }
        Set<ResourceLocation> calibres = new HashSet<>();
        if (g.feed() instanceof GunDef.Feed.Internal in) {
            calibres.addAll(in.calibres());
        } else {
            magazines.forEach(m -> calibres.add(mags.get(m).calibre()));
        }
        return !calibres.isEmpty() && calibres.stream().allMatch(id -> {
            List<AmmoVariant> accepted = Stream.concat(Ammo.variants().stream(),
                            rounds.values().stream().filter(RoundDef::adds).map(RoundDef::variant))
                    .filter(x -> x.calibre().equals(id)).toList();
            Calibre c = Ammo.calibre(id);
            boolean launched = c != null && (c.kind() == CalibreKind.GRENADE || c.kind() == CalibreKind.ROCKET);
            return !accepted.isEmpty() && (launched ? accepted.getFirst().explosive() != null
                    : accepted.stream().allMatch(x -> x.explosive() != null));
        });
    }

    /**
     * WFLib catalogue entries pack defs name: calibres (variant ref => its calibre), guided presets, warheads.
     * Non-catalogue ids left to {@link #link} / {@link #checkWarheads} / {@link #checkLaunchers}. Mod construction.
     */
    public static void requestWflib(Content c, String source) {
        for (Content.WflibRef r : c.unlinked().refs()) {
            AmmoVariant v = r.calibre() ? null : Ammo.catalogueVariant(r.id());
            request(WFLibContent.Kind.CALIBRE, source, r.calibre() ? r.id() : v != null ? v.calibre() : null);
        }
        for (ContentPack p : c.packs()) {
            for (ResourceLocation id : p.defs()) {
                if (c.grenades().get(id) instanceof GrenadeDef g) {
                    request(WFLibContent.Kind.WARHEAD, source, g.warhead());
                }
                if (c.rounds().get(id) instanceof RoundDef r && r.adds()) {
                    AmmoVariant v = r.variant();
                    request(WFLibContent.Kind.CALIBRE, source, v.calibre());
                    if (v.explosive() != null) {
                        request(WFLibContent.Kind.WARHEAD, source, v.explosive().warhead());
                    }
                    for (AmmoVariant.Effect e : v.effects()) {
                        if (e.id().equals(ImpactEffects.EXPLODE) && e.params().get("warhead") instanceof JsonPrimitive j) {
                            request(WFLibContent.Kind.WARHEAD, source, Ids.tryParse(j.getAsString()));
                        }
                    }
                }
                if (c.guns().get(id) instanceof GunDef g) {
                    heldSystems(g, source);
                }
                if (c.guns().get(id) instanceof GunDef g && g.guided() != null) {
                    switch (g.guided().missile()) {
                        case GuidedDef.Preset pr -> request(WFLibContent.Kind.MISSILE, source, pr.id());
                        case GuidedDef.Inline in -> request(WFLibContent.Kind.WARHEAD, source, in.warhead());
                        default -> {
                        }
                    }
                }
            }
        }
    }

    /** WFLib systems a gun's held deliveries emit through: beam => laser; spray => mist + particle (+ fire when igniting). */
    private static void heldSystems(GunDef g, String source) {
        List<Mechanics.Delivery> ds = new ArrayList<>();
        g.fireModes().forEach(m -> ds.add(g.mechanics().delivery(m)));
        if (g.mechanics().altShot()) {
            ds.add(g.mechanics().effective(g.fireModes().getFirst(), true).delivery());
        }
        for (Mechanics.Delivery d : ds) {
            switch (d) {
                case Mechanics.Delivery.Beam b -> WFSystems.require(source, "wflib:laser");
                case Mechanics.Delivery.Spray sp -> {
                    WFSystems.require(source, "wflib:mist", "wflib:particle");
                    if (sp.ignite() != null) {
                        WFSystems.require(source, "wflib:fire");
                    }
                }
                default -> {
                }
            }
        }
    }

    private static void request(WFLibContent.Kind kind, String source, @Nullable ResourceLocation id) {
        if (id != null && WFLibContent.defined(kind, id)) {
            WFLibContent.request(kind, source, id);
        }
    }

    /**
     * Pack calibres, then pack rounds, into WFLib ammo, source = pack id; mod construction. Id already registered
     * (another mod) => {@link PackException} naming both.
     */
    public static void registerAmmo(Content c) {
        List<String> problems = new ArrayList<>();
        for (ContentPack p : c.packs()) {
            for (ResourceLocation id : p.defs()) {
                Calibre cal = c.calibres().get(id);
                if (cal != null) {
                    try {
                        Ammo.register(cal, p.id());
                    } catch (IllegalStateException e) {
                        problems.add(p.id() + ": mineassault/" + id.getNamespace() + "/calibres/" + id.getPath()
                                + ".json: " + e.getMessage());
                    }
                }
            }
        }
        for (ContentPack p : c.packs()) {
            for (ResourceLocation id : p.defs()) {
                RoundDef r = c.rounds().get(id);
                if (r != null && r.adds()) {
                    try {
                        Ammo.register(r.variant(), p.id());
                    } catch (IllegalStateException e) {
                        problems.add(p.id() + ": mineassault/" + id.getNamespace() + "/rounds/" + id.getPath()
                                + ".json: " + e.getMessage());
                    }
                }
            }
        }
        if (!problems.isEmpty()) {
            throw MineAssault.packs().failure(problems);
        }
    }

    // ------------------------------------------------------------------ reading one pack

    private void read(Pack p) {
        String tab = JsonObjectReader.of(p.found.manifest(), "mineassault", sink(p, "pack.mcmeta")).str("tab");
        p.tab = tab == null ? "" : tab;
        Path base = p.root.resolve("mineassault");
        // Key '/'-separated: native '\' > '0' => OS-dependent order.
        TreeMap<String, Path> files = new TreeMap<>();
        if (Files.isDirectory(base)) {
            try (Stream<Path> s = Files.walk(base)) {
                s.filter(Files::isRegularFile).filter(f -> f.getFileName().toString().endsWith(".json"))
                        .forEach(f -> files.put(base.relativize(f).toString().replace('\\', '/'), f));
            } catch (IOException e) {
                problem(p, "mineassault", e.toString());
                return;
            }
        }
        for (Map.Entry<String, Path> en : files.entrySet()) {
            String rel = en.getKey();
            String file = "mineassault/" + rel;
            byte[] bytes = bytes(p, file, en.getValue());
            if (bytes == null) {
                continue;
            }
            String[] parts = rel.split("/");
            if (parts.length < 3 || !(TYPES.contains(parts[1]) || parts[1].equals("tags"))) {
                problem(p, file, "not mineassault/<ns>/<type>/<path>.json");
                continue;
            }
            String path = String.join("/", List.of(parts).subList(2, parts.length));
            path = path.substring(0, path.length() - ".json".length());
            if (!JsonIn.NAMESPACE.matcher(parts[0]).matches() || !JsonIn.PATH.matcher(path).matches()) {
                problem(p, file, "id " + parts[0] + ":" + path + " not [a-z0-9_.-]:[a-z0-9_.-/]");
                continue;
            }
            if (isModId.test(parts[0]) && !parts[0].equals(p.mod)) {
                problem(p, file, "namespace " + parts[0] + " is a mod id");
                continue;
            }
            JsonElement json = json(p, file, new String(bytes, StandardCharsets.UTF_8));
            if (json == null) {
                continue;
            }
            RawDef d = new RawDef(p, parts[1], Ids.of(parts[0], path), file, json);
            (d.type.equals("tags") ? p.tags : p.defs).add(d);
        }
        Path assets = p.root.resolve("assets");
        TreeMap<String, Path> poses = new TreeMap<>();
        if (Files.isDirectory(assets)) {
            try (Stream<Path> s = Files.list(assets)) {
                for (Path ns : s.filter(Files::isDirectory).sorted().toList()) {
                    String n = ns.getFileName().toString().replace("/", "");
                    Path pa = ns.resolve(POSES);
                    if (Files.isDirectory(pa)) {
                        try (Stream<Path> w = Files.walk(pa)) {
                            w.filter(Files::isRegularFile).filter(f -> f.getFileName().toString().endsWith(".glb"))
                                    .forEach(f -> poses.put(n + "/" + POSES + "/"
                                            + pa.relativize(f).toString().replace('\\', '/'), f));
                        }
                    }
                    Path sj = ns.resolve("sounds.json");
                    if (Files.isRegularFile(sj) && json(p, "assets/" + n + "/sounds.json", sj) instanceof JsonObject o) {
                        o.entrySet().forEach(en -> {
                            if (JsonIn.isRl(n + ":" + en.getKey()) && en.getValue() instanceof JsonObject v) {
                                p.sounds.put(Ids.of(n, en.getKey()), v);
                            }
                        });
                    }
                    Path lj = ns.resolve("lang/en_us.json");
                    if (Files.isRegularFile(lj) && json(p, "assets/" + n + "/lang/en_us.json", lj) instanceof JsonObject o) {
                        p.lang.addAll(o.keySet());
                    }
                }
            } catch (IOException e) {
                problem(p, "assets", e.toString());
            }
        }
        for (Map.Entry<String, Path> en : poses.entrySet()) {
            String rel = en.getKey();
            String file = "assets/" + rel;
            byte[] bytes = bytes(p, file, en.getValue());
            if (bytes != null) {
                pose(p, rel, file, bytes);
            }
        }
    }

    /** {@code rel} = {@code <ns>/animations/<path>.glb}. */
    private void pose(Pack p, String rel, String file, byte[] bytes) {
        String ns = rel.substring(0, rel.indexOf('/'));
        String path = rel.substring(ns.length() + POSES.length() + 2, rel.length() - ".glb".length());
        if (!JsonIn.NAMESPACE.matcher(ns).matches() || !JsonIn.PATH.matcher(path).matches()) {
            problem(p, file, "id " + ns + ":" + path + " not [a-z0-9_.-]:[a-z0-9_.-/]");
            return;
        }
        if (isModId.test(ns) && !ns.equals(p.mod)) {
            problem(p, file, "namespace " + ns + " is a mod id (built-in sets cannot be overridden)");
            return;
        }
        List<String> bad = PoseSets.problems(bytes);
        if (!bad.isEmpty()) {
            bad.forEach(m -> problem(p, file, m));
            return;
        }
        ResourceLocation id = Ids.of(ns, path);
        p.poses.put(id, new RawPose(p, id, file, new PoseFile(bytes)));
    }

    /** Null => unreadable (reported). */
    @Nullable
    private byte[] bytes(Pack p, String file, Path f) {
        try {
            return Files.readAllBytes(f);
        } catch (IOException e) {
            problem(p, file, e.toString());
            return null;
        }
    }

    @Nullable
    private JsonElement json(Pack p, String file, Path path) {
        try {
            return json(p, file, Files.readString(path));
        } catch (IOException e) {
            problem(p, file, e.toString());
            return null;
        }
    }

    @Nullable
    private JsonElement json(Pack p, String file, String text) {
        try {
            return JsonIn.parse(text);
        } catch (Exception e) {
            problem(p, file, "invalid JSON: " + e.getMessage());
            return null;
        }
    }
}
