package com.wf.mineassault.harness;

import com.warfactory.medical.body.MedicalProfile;
import com.warfactory.medical.body.api.MedicalState;
import com.warfactory.medical.body.attachment.MedicalAttachments;
import com.warfactory.medical.body.limb.LimbType;
import com.warfactory.medical.body.trauma.TreatmentAction;
import com.warfactory.medical.treatment.MedicalActionService;
import com.warfactory.medical.treatment.MedicalItem;
import com.warfactory.medical.treatment.Treatment;
import com.warfactory.medical.treatment.TreatmentService;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;

/** Optional WFMedical integration: inspect needs, then use the same timed/consuming actions as a player. */
final class BotMedical {
    record Condition(boolean downed, boolean hands, boolean legs, boolean sprint, double blood, double bleeding, float pain) {
        static final Condition HEALTHY = new Condition(false, false, false, false, 1, 0, 0);
        boolean needsHelp() { return downed || hands || legs || bleeding > 0.01 || blood < 0.85; }
        boolean critical() { return downed || blood < 0.75 || bleeding > 0.5; }
        double urgency() { return (downed ? 100 : 0) + bleeding * 10 + (1 - blood) * 20 + (hands || legs ? 10 : 0); }
    }
    record Plan(ResourceLocation item, String limb, int slot, double priority) {}

    private BotMedical() {}

    static boolean present() { return ModList.get() != null && ModList.get().isLoaded("wfmedical"); }

    private static MedicalProfile profile(ServerPlayer p) {
        var data = MedicalAttachments.get(p);
        return data == null ? null : data.getProfile();
    }

    static Condition condition(ServerPlayer p) {
        if (!present()) return Condition.HEALTHY;
        MedicalProfile profile = profile(p);
        if (profile == null) return Condition.HEALTHY;
        var stats = profile.cached();
        return new Condition(MedicalState.isDowned(p) || MedicalState.isUnconscious(p),
                MedicalState.isHandsDisabled(p), MedicalState.isBothLegsDisabled(p), MedicalState.isSprintBlocked(p),
                profile.getBloodMl() / Math.max(1, profile.getMaxBloodMl()), stats.totalBleeding(), stats.totalPain());
    }

    static boolean active(ServerPlayer p) {
        return present() && profile(p) != null && profile(p).hasActiveTreatment();
    }

    static void cancel(ServerPlayer p) {
        if (present()) MedicalActionService.cancel(p, "bot_interrupted");
    }

    static boolean begin(ServerPlayer actor, ServerPlayer patient, Plan plan) {
        if (!present() || plan == null) return false;
        return MedicalActionService.start(actor, plan.item(), plan.limb() == null ? null : LimbType.valueOf(plan.limb()),
                actor == patient ? -1 : patient.getId());
    }

    static boolean revive(ServerPlayer actor, ServerPlayer patient) {
        return present() && MedicalActionService.startResuscitation(actor, patient.getId());
    }

    /** Choose a useful item actually carried by the actor, with haemorrhage/volume before wound repair and CPR. */
    static Plan plan(ServerPlayer actor, ServerPlayer patient) {
        if (!present()) return null;
        MedicalProfile profile = profile(patient);
        if (profile == null) return null;
        Condition condition = condition(patient);
        Plan best = null;
        for (int slot = 0; slot < actor.getInventory().items.size(); slot++) {
            ItemStack stack = actor.getInventory().getItem(slot);
            if (stack.isEmpty() || !(stack.getItem() instanceof MedicalItem item)
                    || actor != patient && item.isSelfOnly()) continue;
            Treatment treatment = item.getTreatment();
            if (treatment == null) continue;
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(item);
            if (treatment.action() == TreatmentAction.RESTORE_BLOOD) {
                if (condition.blood < 0.85) best = better(best, new Plan(id, null, slot, 70 + (1 - condition.blood) * 20));
            } else if (treatment.action() == TreatmentAction.REDUCE_PAIN) {
                if (condition.pain > 0.3 && profile.getPainSuppression() < treatment.magnitude() - 0.01)
                    best = better(best, new Plan(id, null, slot, 15 + condition.pain));
            } else for (LimbType limb : LimbType.VALUES) {
                if (!TreatmentService.canTreatLimb(profile, treatment, limb)) continue;
                double usefulness = 0;
                for (var trauma : profile.limb(limb).getTraumas()) {
                    var response = trauma.getType().response(treatment.action());
                    if (response == null || !treatment.appliesTo(trauma.getType().getCategory())) continue;
                    double value = switch (response.effect()) {
                        case STOP_BLEED -> trauma.bleeding() > 0 ? 120 + trauma.bleeding() * 20 : 0;
                        case REDUCE_BLEED -> trauma.bleeding() > 0 ? 95 + trauma.bleeding() * 20 : 0;
                        case SUTURE -> trauma.bleeding() > 0 ? 110 + trauma.bleeding() * 20 : !trauma.isClosed() ? 25 : 0;
                        case STABILIZE -> !trauma.isStabilized() ? 45 : 0;
                        case HEAL -> trauma.getSeverity() > 0 ? 30 + trauma.getSeverity() : 0;
                    };
                    usefulness = Math.max(usefulness, value);
                }
                if (usefulness > 0) best = better(best, new Plan(id, limb.name(), slot,
                        usefulness - treatment.useDurationTicks() * 0.005));
            }
        }
        return best;
    }

    private static Plan better(Plan a, Plan b) { return a == null || b.priority > a.priority ? b : a; }

    static void equip(ServerPlayer p, Plan plan) {
        int slot = plan.slot;
        if (slot >= 9) {
            ItemStack displaced = p.getInventory().getItem(6);
            p.getInventory().setItem(6, p.getInventory().getItem(slot));
            p.getInventory().setItem(slot, displaced);
            slot = 6;
        }
        p.getInventory().selected = slot;
    }

    static void kit(ServerPlayer p, boolean medic) {
        if (!present()) return;
        for (String name : new String[]{"bandage", "splint", "blood_bag", "medkit", "painkillers", "suture_kit"}) {
            var item = BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("wfmedical:" + name)).orElse(null);
            if (item != null) p.getInventory().add(new ItemStack(item, medic ? 4 : 1));
        }
    }

    static int count(ServerPlayer p, ResourceLocation id) {
        int count = 0;
        for (ItemStack stack : p.getInventory().items)
            if (BuiltInRegistries.ITEM.getKey(stack.getItem()).equals(id)) count += stack.getCount();
        return count;
    }
}
