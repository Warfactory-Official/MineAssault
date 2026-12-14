package com.wf.mineassault.pack;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.api.feature.ArmorFeature;
import com.wf.mineassault.pack.api.feature.FeatureConfig;
import com.wf.mineassault.pack.def.ArmorBonus;
import com.wf.mineassault.pack.def.ArmorDef;
import com.wf.wflib.armor.api.exo.ArmorBattery;
import com.wf.wflib.armor.api.exo.ExoProfiles;
import com.wf.wflib.armor.api.exo.ExoSpec;
import com.wf.wflib.armor.api.exo.ExoStacks;
import com.wf.wflib.backpack.api.WornGear;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.event.entity.living.LivingEquipmentChangeEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import com.wf.wflib.platform.ids.Ids;

/**
 * Worn pack armour runtime (armour slots + worn carrier / mask), server: {@link ArmorFeature} hooks, {@code attributes}
 * / {@code effects} as transient modifiers / ambient effects, {@code set} bonuses. Exo piece with an empty battery /
 * cell => inert. Defs read live (content reload).
 */
public final class ArmorFeatures {
    private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
            EquipmentSlot.FEET};
    private static final WornGear[] GEAR = {WornGear.CARRIER, WornGear.MASK};
    static final int SYNC_TICKS = 10;
    /** > 200: night vision flickers below. */
    static final int EFFECT_TICKS = 300;
    private static final int EFFECT_REFRESH = EFFECT_TICKS - 2 * SYNC_TICKS;

    @Nullable
    private static Content seen;
    private static boolean any;
    private static final Map<LivingEntity, Applied> APPLIED = Collections.synchronizedMap(new WeakHashMap<>());

    private record Worn(ItemStack stack, ArmorDef def) {
    }

    /** Modifier ids per attribute + effect amplifiers this class put on the entity. */
    private record Applied(Map<ResourceLocation, Set<ResourceLocation>> modifiers, Map<ResourceLocation, Integer> effects) {
    }

    private ArmorFeatures() {
    }

    /** Some armour def has features, attributes, effects or a set (recomputed per content swap). */
    private static boolean any() {
        Content c = MineAssault.content();
        if (c != seen) {
            seen = c;
            any = c.armor().values().stream().anyMatch(d -> !d.features().isEmpty() || !d.attributes().isEmpty()
                    || !d.effects().isEmpty() || d.set() != null);
        }
        return any;
    }

    @Nullable
    static ArmorDef def(ItemStack s) {
        return switch (s.getItem()) {
            case PackArmorItem a -> a.def();
            case PackCarrierItem c -> c.def();
            case PackMaskItem m -> m.def();
            default -> null;
        };
    }

    /**
     * Worn, live pieces: exo pieces need energy. Gear via {@code hasData}: {@code getData} creates the attachment on
     * every ticked entity. Empty => shared {@link List#of()}, no per-tick allocation.
     */
    private static List<Worn> worn(LivingEntity e) {
        List<Worn> out = List.of();
        for (EquipmentSlot slot : ARMOR) {
            out = add(out, e.getItemBySlot(slot));
        }
        for (WornGear g : GEAR) {
            if (e.hasData(g.worn)) {
                out = add(out, e.getData(g.worn));
            }
        }
        return out;
    }

    private static List<Worn> add(List<Worn> out, ItemStack s) {
        ArmorDef d = def(s);
        if (d == null || !powered(s)) {
            return out;
        }
        List<Worn> grown = out.isEmpty() ? new ArrayList<>(ARMOR.length + GEAR.length) : out;
        grown.add(new Worn(s, d));
        return grown;
    }

    static boolean powered(ItemStack s) {
        ExoSpec exo = ExoProfiles.of(s);
        if (exo == null || !exo.draws()) {
            return true;
        }
        if (exo.cell() != null) {
            return ExoStacks.charge(s, exo.cell()) > 0;
        }
        ItemStack battery = ExoStacks.battery(s);
        return !battery.isEmpty() && ArmorBattery.stored(battery) > 0;
    }

    /** Declaring piece of every set with at least {@code pieces} worn members. */
    static List<Worn> sets(List<Worn> worn) {
        if (worn.size() < 2) {
            return List.of();
        }
        Map<ResourceLocation, Integer> count = new HashMap<>();
        for (Worn w : worn) {
            if (w.def().set() != null) {
                count.merge(w.def().set().id(), 1, Integer::sum);
            }
        }
        List<Worn> out = new ArrayList<>(1);
        for (Worn w : worn) {
            ArmorBonus.Set set = w.def().set();
            if (set != null && set.declares() && count.get(set.id()) >= set.pieces()) {
                out.add(w);
            }
        }
        return out;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void onEntityTick(EntityTickEvent.Post e) {
        if (!(e.getEntity() instanceof LivingEntity living) || living.level().isClientSide() || !any()) {
            return;
        }
        List<Worn> worn = worn(living);
        if (worn.isEmpty() && !APPLIED.containsKey(living)) {
            return;
        }
        List<Worn> sets = sets(worn);
        for (Worn w : worn) {
            for (FeatureConfig c : w.def().features().values()) {
                ((ArmorFeature) c.feature()).tick(living, w.stack(), w.def(), c.config());
            }
        }
        for (Worn w : sets) {
            for (FeatureConfig c : w.def().set().features().values()) {
                ((ArmorFeature) c.feature()).tick(living, w.stack(), w.def(), c.config());
            }
        }
        if ((living.tickCount + living.getId()) % SYNC_TICKS == 0) {
            sync(living, worn, sets);
        }
    }

    public static void onEquipmentChange(LivingEquipmentChangeEvent e) {
        LivingEntity living = e.getEntity();
        if (!living.level().isClientSide() && (any() || APPLIED.containsKey(living))) {
            refresh(living);
        }
    }

    /** Re-derives modifiers / effects now; also the seam for entities that do not tick (FakePlayer). */
    public static void refresh(LivingEntity living) {
        List<Worn> worn = worn(living);
        sync(living, worn, sets(worn));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void onIncomingDamage(LivingIncomingDamageEvent e) {
        LivingEntity living = e.getEntity();
        if (living.level().isClientSide() || !any()) {
            return;
        }
        List<Worn> worn = worn(living);
        if (worn.isEmpty()) {
            return;
        }
        for (Worn w : worn) {
            for (FeatureConfig c : w.def().features().values()) {
                e.setAmount(((ArmorFeature) c.feature()).hurt(living, w.stack(), w.def(), c.config(), e.getSource(),
                        e.getAmount()));
            }
        }
        for (Worn w : sets(worn)) {
            for (FeatureConfig c : w.def().set().features().values()) {
                e.setAmount(((ArmorFeature) c.feature()).hurt(living, w.stack(), w.def(), c.config(), e.getSource(),
                        e.getAmount()));
            }
        }
    }

    /** Desired modifiers / effects from {@code worn} + {@code sets}; stale ones this class added are removed. */
    static void sync(LivingEntity living, List<Worn> worn, List<Worn> sets) {
        Map<ResourceLocation, Map<ResourceLocation, AttributeModifier>> modifiers = new HashMap<>();
        Map<ResourceLocation, Integer> effects = new HashMap<>();
        for (Worn w : worn) {
            String base = "armor/" + w.def().id().getNamespace() + "/" + w.def().id().getPath() + "/";
            collect(base, w.def().attributes(), w.def().effects(), modifiers, effects);
        }
        for (Worn w : sets) {
            ArmorBonus.Set set = w.def().set();
            collect("set/" + set.id().getNamespace() + "/" + set.id().getPath() + "/", set.attributes(), set.effects(),
                    modifiers, effects);
        }
        Applied before = APPLIED.get(living);
        if (before == null && modifiers.isEmpty() && effects.isEmpty()) {
            return;
        }
        if (before != null) {
            before.modifiers().forEach((attr, ids) -> {
                AttributeInstance inst = instance(living, attr);
                Map<ResourceLocation, AttributeModifier> keep = modifiers.getOrDefault(attr, Map.of());
                if (inst != null) {
                    ids.stream().filter(id -> !keep.containsKey(id)).forEach(inst::removeModifier);
                }
            });
            before.effects().forEach((id, amp) -> {
                if (!effects.containsKey(id)) {
                    Holder<MobEffect> effect = effect(id);
                    MobEffectInstance cur = effect == null ? null : living.getEffect(effect);
                    if (cur != null && cur.isAmbient() && cur.getAmplifier() == amp && cur.getDuration() <= EFFECT_TICKS) {
                        living.removeEffect(effect);
                    }
                }
            });
        }
        Map<ResourceLocation, Set<ResourceLocation>> appliedModifiers = new HashMap<>();
        modifiers.forEach((attr, byId) -> {
            AttributeInstance inst = instance(living, attr);
            if (inst == null) {
                return;
            }
            byId.forEach((id, m) -> {
                AttributeModifier cur = inst.getModifier(id);
                if (cur == null || cur.amount() != m.amount() || cur.operation() != m.operation()) {
                    inst.addOrUpdateTransientModifier(m);
                }
            });
            appliedModifiers.put(attr, Set.copyOf(byId.keySet()));
        });
        effects.forEach((id, amp) -> {
            Holder<MobEffect> effect = effect(id);
            if (effect == null) {
                return;
            }
            MobEffectInstance cur = living.getEffect(effect);
            if (cur == null || cur.getAmplifier() < amp || cur.getAmplifier() == amp && cur.isAmbient()
                    && cur.getDuration() <= EFFECT_REFRESH) {
                living.addEffect(new MobEffectInstance(effect, EFFECT_TICKS, amp, true, false, true));
            }
        });
        if (appliedModifiers.isEmpty() && effects.isEmpty()) {
            APPLIED.remove(living);
        } else {
            APPLIED.put(living, new Applied(appliedModifiers, Map.copyOf(effects)));
        }
    }

    private static void collect(String base, List<ArmorBonus.Attribute> attributes, List<ArmorBonus.Effect> effects,
                                Map<ResourceLocation, Map<ResourceLocation, AttributeModifier>> modifiers,
                                Map<ResourceLocation, Integer> effectsOut) {
        for (int i = 0; i < attributes.size(); i++) {
            ArmorBonus.Attribute a = attributes.get(i);
            ResourceLocation id = Ids.of(MineAssault.MOD_ID, base + i);
            modifiers.computeIfAbsent(a.attribute(), k -> new HashMap<>())
                    .put(id, new AttributeModifier(id, a.amount(), a.operation()));
        }
        for (ArmorBonus.Effect e : effects) {
            effectsOut.merge(e.effect(), e.amplifier(), Math::max);
        }
    }

    @Nullable
    private static AttributeInstance instance(LivingEntity living, ResourceLocation attr) {
        Optional<Holder.Reference<Attribute>> h = BuiltInRegistries.ATTRIBUTE.getHolder(ResourceKey.create(Registries.ATTRIBUTE, attr));
        return h.map(living::getAttribute).orElse(null);
    }

    @Nullable
    private static Holder<MobEffect> effect(ResourceLocation id) {
        return BuiltInRegistries.MOB_EFFECT.getHolder(ResourceKey.create(Registries.MOB_EFFECT, id)).orElse(null);
    }

    /** Common setup / reload: unknown attribute or effect ids, set declared by != 1 piece. */
    static void check(List<String> problems, String file, ArmorDef a) {
        a.attributes().forEach(x -> attribute(problems, file + "attributes: ", x.attribute()));
        a.effects().forEach(x -> effectId(problems, file + "effects: ", x.effect()));
        if (a.set() != null) {
            a.set().attributes().forEach(x -> attribute(problems, file + "set.attributes: ", x.attribute()));
            a.set().effects().forEach(x -> effectId(problems, file + "set.effects: ", x.effect()));
        }
    }

    private static void attribute(List<String> problems, String at, ResourceLocation id) {
        if (!BuiltInRegistries.ATTRIBUTE.containsKey(id)) {
            problems.add(at + "attribute " + id + " unknown");
        }
    }

    private static void effectId(List<String> problems, String at, ResourceLocation id) {
        if (!BuiltInRegistries.MOB_EFFECT.containsKey(id)) {
            problems.add(at + "effect " + id + " unknown");
        }
    }

    /** Each set id: exactly one declaring piece; {@code pieces} <= members. Pure (pack load). */
    static void checkSets(Map<ResourceLocation, ArmorDef> armor, List<String> problems) {
        Map<ResourceLocation, List<ArmorDef>> members = new TreeMap<>();
        armor.values().stream().filter(d -> d.set() != null)
                .forEach(d -> members.computeIfAbsent(d.set().id(), k -> new ArrayList<>()).add(d));
        members.forEach((id, defs) -> {
            List<ArmorDef> declaring = defs.stream().filter(d -> d.set().declares()).toList();
            if (declaring.size() != 1) {
                problems.add("armour set " + id + ": " + declaring.size() + " pieces declare the bonus, expected 1 "
                        + defs.stream().map(d -> d.id().toString()).sorted().toList());
            } else if (declaring.getFirst().set().pieces() > defs.size()) {
                problems.add("armour set " + id + ": pieces " + declaring.getFirst().set().pieces() + " above its "
                        + defs.size() + " members");
            }
        });
    }
}
