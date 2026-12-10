package com.wf.mineassault.gun;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.wf.mineassault.pack.def.GunDef.FireMode;
import com.wf.mineassault.pack.def.Slot;
import com.wf.wflib.ammo.api.AmmoCodecs;
import com.wf.wflib.barrel.api.BarrelState;
import com.wf.wflib.magazine.api.MagContents;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.Holder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;

import java.util.*;

/**
 * {@code mag}: magazine / belt feeds. {@code internal}: internal feed, links 1. {@code sight}: active entry of
 * {@code Sights.list}. {@code ironZero}: zero index of the iron sight. {@code magnifier}: flip magnifier up.
 * {@code light}: fitted flashlights on. {@code laserOff}: the lasers of combined laser + flashlight units are off
 * ({@link com.wf.mineassault.attach.WeaponLight.Mode}; other lasers are always on). {@code under}: the underbarrel weapon fires ({@link Underbarrel}).
 * {@code barrel}: fitted barrel's heat + wear ({@code GunDef.barrel}); underbarrel weapons none. {@code cheek}: ADS
 * eye notch CHEEK -> CHEEK_END ({@code GunDef.cheekNotches}). {@code wear}: part wear ({@code GunDef.maintenance}).
 * {@code spent}: fired cases left in a {@code cylinder} feed's chambers, dumped by the next load. {@code cell}: seated
 * energy cell / fluid canister ({@code GunDef.Feed.Cell}). {@code oneHand}: one-hand grip ({@code Mechanics.oneHand}).
 */
public record GunState(Optional<MagRef> mag, MagContents internal, Optional<ResourceLocation> chamber, Bolt bolt,
                       FireMode mode, Map<Slot, Mount> attachments, int sight, int ironZero, boolean magnifier,
                       boolean light, boolean laserOff, boolean under, BarrelState barrel, int cheek,
                       PartWear wear, int spent, Optional<CellRef> cell, boolean oneHand) {
    /** Composite group takes at most 16 fields: {@code cell} rides beside. */
    private static final MapCodec<GunState> BASE = RecordCodecBuilder.mapCodec(i -> i.group(
            MagRef.CODEC.optionalFieldOf("mag").forGetter(GunState::mag),
            MagContents.CODEC.validate(c -> c.links() == 1 ? DataResult.success(c)
                            : DataResult.error(() -> "internal feed links " + c.links()))
                    .optionalFieldOf("internal", MagContents.EMPTY).forGetter(GunState::internal),
            AmmoCodecs.VARIANT.optionalFieldOf("chamber").forGetter(GunState::chamber),
            Codecs.named(Bolt.values()).optionalFieldOf("bolt", Bolt.READY).forGetter(GunState::bolt),
            Codecs.named(FireMode.values()).fieldOf("mode").forGetter(GunState::mode),
            Codec.unboundedMap(Slot.CODEC, Mount.CODEC)
                    .optionalFieldOf("attachments", Map.of()).forGetter(GunState::attachments),
            Codec.intRange(0, Integer.MAX_VALUE).optionalFieldOf("sight", 0).forGetter(GunState::sight),
            Codec.intRange(0, Integer.MAX_VALUE).optionalFieldOf("ironZero", 0).forGetter(GunState::ironZero),
            Codec.BOOL.optionalFieldOf("magnifier", false).forGetter(GunState::magnifier),
            Codec.BOOL.optionalFieldOf("light", false).forGetter(GunState::light),
            Codec.BOOL.optionalFieldOf("laserOff", false).forGetter(GunState::laserOff),
            Codec.BOOL.optionalFieldOf("under", false).forGetter(GunState::under),
            BarrelState.CODEC.optionalFieldOf("barrel", BarrelState.NEW).forGetter(GunState::barrel),
            Codec.intRange(0, Integer.MAX_VALUE).optionalFieldOf("cheek", 0).forGetter(GunState::cheek),
            PartWear.CODEC.optionalFieldOf("wear", PartWear.NEW).forGetter(GunState::wear),
            Codec.intRange(0, Integer.MAX_VALUE).optionalFieldOf("spent", 0).forGetter(GunState::spent)
    ).apply(i, (mag, internal, chamber, bolt, mode, attachments, sight, ironZero, magnifier, light, laserOff, under,
            barrel, cheek, wear, spent) -> new GunState(mag, internal, chamber, bolt, mode, attachments, sight,
            ironZero, magnifier, light, laserOff, under, barrel, cheek, wear, spent, Optional.empty(), false)));

    public static final Codec<GunState> CODEC = RecordCodecBuilder.create(i -> i.group(
            BASE.forGetter(s -> s),
            CellRef.CODEC.optionalFieldOf("cell").forGetter(GunState::cell),
            Codec.BOOL.optionalFieldOf("oneHand", false).forGetter(GunState::oneHand)
    ).apply(i, (base, cell, oneHand) -> base.withCell(cell).withOneHand(oneHand)));

    public static final StreamCodec<RegistryFriendlyByteBuf, GunState> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.optional(MagRef.STREAM_CODEC), GunState::mag,
            MagContents.STREAM_CODEC, GunState::internal,
            Breech.STREAM_CODEC, Breech::of,
            ByteBufCodecs.<RegistryFriendlyByteBuf, Slot, Mount, Map<Slot, Mount>>map(HashMap::new,
                    Slot.STREAM_CODEC.cast(), Mount.STREAM_CODEC), GunState::attachments,
            Settings.STREAM_CODEC, Settings::of,
            ByteBufCodecs.optional(CellRef.STREAM_CODEC), GunState::cell,
            GunState::of);

    public GunState {
        if (internal.links() != 1) {
            throw new IllegalArgumentException("internal feed links " + internal.links());
        }
        attachments = Slot.sorted(attachments);
    }

    public GunState(Optional<MagRef> mag, MagContents internal, Optional<ResourceLocation> chamber, Bolt bolt,
                    FireMode mode, Map<Slot, Mount> attachments) {
        this(mag, internal, chamber, bolt, mode, attachments, 0, 0, false, false, false, false, BarrelState.NEW, 0,
                PartWear.NEW, 0, Optional.empty(), false);
    }

    /** Without {@code laserOff} (off => lasers on): every caller that predates it. */
    public GunState(Optional<MagRef> mag, MagContents internal, Optional<ResourceLocation> chamber, Bolt bolt,
                    FireMode mode, Map<Slot, Mount> attachments, int sight, int ironZero, boolean magnifier,
                    boolean light, boolean under) {
        this(mag, internal, chamber, bolt, mode, attachments, sight, ironZero, magnifier, light, false, under,
                BarrelState.NEW, 0, PartWear.NEW, 0, Optional.empty(), false);
    }

    /** Chamber + bolt + barrel + part wear + spent; one stream field (composite takes at most 6). */
    record Breech(Optional<ResourceLocation> chamber, Bolt bolt, BarrelState barrel, PartWear wear, int spent) {
        static final StreamCodec<RegistryFriendlyByteBuf, Breech> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.optional(AmmoCodecs.VARIANT_STREAM).cast(), Breech::chamber,
                Codecs.ordinal(Bolt.values()), Breech::bolt,
                BarrelState.STREAM_CODEC.cast(), Breech::barrel,
                PartWear.STREAM_CODEC.cast(), Breech::wear,
                ByteBufCodecs.VAR_INT.map(Settings::nonNegative, n -> n), Breech::spent,
                Breech::new);

        static Breech of(GunState s) {
            return new Breech(s.chamber, s.bolt, s.barrel, s.wear, s.spent);
        }
    }

    /**
     * Mode + sight choice; {@code flags}: bit 0 = light, 1 = laserOff, 2 = magnifier, 3 = under, 4 = oneHand (composite
     * takes at most 6 fields).
     */
    record Settings(FireMode mode, int sight, int ironZero, int flags, int cheek) {
        static final StreamCodec<ByteBuf, Settings> STREAM_CODEC = StreamCodec.composite(
                Codecs.ordinal(FireMode.values()), Settings::mode,
                ByteBufCodecs.VAR_INT.map(Settings::nonNegative, n -> n), Settings::sight,
                ByteBufCodecs.VAR_INT.map(Settings::nonNegative, n -> n), Settings::ironZero,
                ByteBufCodecs.VAR_INT.map(Settings::nonNegative, n -> n), Settings::flags,
                ByteBufCodecs.VAR_INT.map(Settings::nonNegative, n -> n), Settings::cheek,
                Settings::new);

        static Settings of(GunState s) {
            return new Settings(s.mode, s.sight, s.ironZero,
                    (s.light ? 1 : 0) | (s.laserOff ? 2 : 0) | (s.magnifier ? 4 : 0) | (s.under ? 8 : 0)
                            | (s.oneHand ? 16 : 0), s.cheek);
        }

        private static int nonNegative(int n) {
            if (n < 0) {
                throw new DecoderException("negative gun setting " + n);
            }
            return n;
        }
    }

    private static GunState of(Optional<MagRef> mag, MagContents internal, Breech b, Map<Slot, Mount> attachments,
                               Settings st, Optional<CellRef> cell) {
        return new GunState(mag, internal, b.chamber, b.bolt, st.mode, attachments, st.sight, st.ironZero,
                (st.flags & 4) != 0, (st.flags & 1) != 0, (st.flags & 2) != 0, (st.flags & 8) != 0, b.barrel, st.cheek, b.wear, b.spent,
                cell, (st.flags & 16) != 0);
    }

    /** Every fitted attachment item, depth first. */
    public List<Holder<Item>> fitted() {
        if (attachments.isEmpty()) {
            return List.of();
        }
        List<Holder<Item>> out = new ArrayList<>();
        collect(attachments, out);
        return out;
    }

    private static void collect(Map<Slot, Mount> m, List<Holder<Item>> out) {
        for (Mount x : m.values()) {
            out.add(x.item());
            collect(x.children(), out);
        }
    }

    public GunState withMag(Optional<MagRef> m) {
        return new GunState(m, internal, chamber, bolt, mode, attachments, sight, ironZero, magnifier, light, laserOff, under, barrel, cheek, wear, spent, cell, oneHand);
    }

    public GunState withInternal(MagContents c) {
        return new GunState(mag, c, chamber, bolt, mode, attachments, sight, ironZero, magnifier, light, laserOff, under, barrel, cheek, wear, spent, cell, oneHand);
    }

    public GunState withChamber(Optional<ResourceLocation> c, Bolt b) {
        return new GunState(mag, internal, c, b, mode, attachments, sight, ironZero, magnifier, light, laserOff, under, barrel, cheek, wear, spent, cell, oneHand);
    }

    public GunState withMode(FireMode m) {
        return new GunState(mag, internal, chamber, bolt, m, attachments, sight, ironZero, magnifier, light, laserOff, under, barrel, cheek, wear, spent, cell, oneHand);
    }

    /** New tree => sight 0 (the list changed). */
    public GunState withAttachments(Map<Slot, Mount> a) {
        return new GunState(mag, internal, chamber, bolt, mode, a, 0, ironZero, magnifier, light, laserOff, under, barrel, cheek, wear, spent, cell, oneHand);
    }

    /** Same sights (notch / zero change): sight kept. */
    public GunState withTree(Map<Slot, Mount> a) {
        return new GunState(mag, internal, chamber, bolt, mode, a, sight, ironZero, magnifier, light, laserOff, under, barrel, cheek, wear, spent, cell, oneHand);
    }

    public GunState withSight(int s) {
        return new GunState(mag, internal, chamber, bolt, mode, attachments, s, ironZero, magnifier, light, laserOff, under, barrel, cheek, wear, spent, cell, oneHand);
    }

    public GunState withIronZero(int z) {
        return new GunState(mag, internal, chamber, bolt, mode, attachments, sight, z, magnifier, light, laserOff, under, barrel, cheek, wear, spent, cell, oneHand);
    }

    public GunState withMagnifier(boolean up) {
        return new GunState(mag, internal, chamber, bolt, mode, attachments, sight, ironZero, up, light, laserOff, under, barrel, cheek, wear, spent, cell, oneHand);
    }

    public GunState withUnder(boolean u) {
        return new GunState(mag, internal, chamber, bolt, mode, attachments, sight, ironZero, magnifier, light, laserOff, u, barrel, cheek, wear, spent, cell, oneHand);
    }

    public GunState withLaserOff(boolean off) {
        return new GunState(mag, internal, chamber, bolt, mode, attachments, sight, ironZero, magnifier, light, off, under, barrel, cheek, wear, spent, cell, oneHand);
    }

    public GunState withBarrel(BarrelState b) {
        return new GunState(mag, internal, chamber, bolt, mode, attachments, sight, ironZero, magnifier, light, laserOff, under, b, cheek, wear, spent, cell, oneHand);
    }

    public GunState withCheek(int c) {
        return new GunState(mag, internal, chamber, bolt, mode, attachments, sight, ironZero, magnifier, light, laserOff, under, barrel, c, wear, spent, cell, oneHand);
    }

    public GunState withWear(PartWear w) {
        return new GunState(mag, internal, chamber, bolt, mode, attachments, sight, ironZero, magnifier, light, laserOff, under, barrel, cheek, w, spent, cell, oneHand);
    }

    public GunState withSpent(int n) {
        return new GunState(mag, internal, chamber, bolt, mode, attachments, sight, ironZero, magnifier, light, laserOff, under, barrel, cheek, wear, n, cell, oneHand);
    }

    public GunState withCell(Optional<CellRef> c) {
        return new GunState(mag, internal, chamber, bolt, mode, attachments, sight, ironZero, magnifier, light, laserOff, under, barrel, cheek, wear, spent, c, oneHand);
    }

    public GunState withOneHand(boolean on) {
        return new GunState(mag, internal, chamber, bolt, mode, attachments, sight, ironZero, magnifier, light, laserOff, under, barrel, cheek, wear, spent, cell, on);
    }

    public GunState withLight(boolean on) {
        return new GunState(mag, internal, chamber, bolt, mode, attachments, sight, ironZero, magnifier, on, laserOff, under, barrel, cheek, wear, spent, cell, oneHand);
    }
}
