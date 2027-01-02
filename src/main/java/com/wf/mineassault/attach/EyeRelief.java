package com.wf.mineassault.attach;

import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticInterface;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.List;

/**
 * ADS eye of a fitted sight on its line of sight, both sides. Positions: mm ahead of the cheek point (rail {@code eye}
 * plane when authored).
 *
 * @param at       eye, {@link Mount#relief} applied
 * @param target   eye at relief 0 notches, before the limits
 * @param lo       limit toward the butt; {@code hi}: toward the sight
 * @param lens     lens (raised add-on magnifier: its rear)
 * @param authored the sight's SIGHT_EYE
 * @param relief   {@code lens - target} where off-target costs picture; 0 => none (collimated)
 */
public record EyeRelief(float at, float target, float lo, float hi, float lens, float authored, float relief) {
    /** {@link Mount#relief} step. */
    public static final float STEP_MM = 5;
    /** Head travel from the cheek point: back along the stock, forward past it. */
    static final float BACK_MM = 60, FORWARD_MM = 165;
    /** Sight body rear to eye, at least. */
    static final float EYEPIECE_MM = 20;
    /** Free travel kept around the eye a fixed (non-rail) sight was built for. */
    static final float FIXED_MM = 30;
    /** Collimated window: eye at the cheek, this far from the glass at least. */
    static final float WINDOW_MM = 100;
    /** Raised add-on magnifier. */
    static final float MAGNIFIER_MM = 80;
    /** Relative error bounds of {@link Grade}; {@code ScopeMath.RELIEF_LOSS} 1.5 => hole 85 % / 62 % of the lens. */
    static final float OPTIMAL = 0.1F, GOOD = 0.25F;

    public enum Grade {OPTIMAL, GOOD, BAD}

    /** Null => eye not adjustable: no fitted sight, weapon / fullscreen sight, no cheek. */
    @Nullable
    public static EyeRelief of(GunDef gun, GunState s, Sights.Sight sight) {
        if (sight.kind() != Sights.Kind.FITTED || !gun.semanticRig().has(RigRole.CHEEK)) {
            return null;
        }
        List<Slot> path = sight.path();
        Mount m = Tree.mount(s.attachments(), path);
        AttachmentDef.Sight mode = m.def().sight(sight.channel());
        if (mode.fullscreen()) {
            return null;
        }
        float mm = 1000 * gun.metresPerUnit();
        Matrix4f frame = sight.eyeFrame();
        Vector3f forward = frame.transformDirection(new Vector3f(0, 0, -1)).normalize();
        GunDef.SlotDef root = gun.slots().get(path.getFirst());
        Vector3f face = face(gun, s, root.rail());
        float authored = along(frame.getTranslation(new Vector3f()), face, forward, mm);
        float lens = along(sight.lensFrame().getTranslation(new Vector3f()), face, forward, mm);
        float body = Float.MAX_VALUE;
        for (int i = 1; i <= path.size(); i++) {
            body = Math.min(body, rear(gun, s, path.subList(0, i), face, forward, mm));
        }
        float target, relief;
        Slot magnifier = magnifier(gun, s, root.rail());
        float magnifierRear = magnifier == null ? Float.NaN : rear(gun, s, List.of(magnifier), face, forward, mm);
        if (!(magnifierRear < lens)) {
            magnifier = null;
        }
        if (magnifier != null) {
            body = Math.min(body, magnifierRear);
        }
        if (magnifier != null && !mode.pip()) {
            lens = magnifierRear;
            relief = MAGNIFIER_MM;
            target = lens - relief;
        } else if (mode.pip()) {
            relief = mode.eyeRelief() != null ? mode.eyeRelief() * 1000 : lens - authored;
            target = lens - relief;
        } else {
            relief = 0;
            target = Math.min(0, lens - WINDOW_MM);
        }
        float lo = -BACK_MM, hi = FORWARD_MM;
        if (root.rail() == null) {
            lo = Math.min(lo, target - FIXED_MM);
            hi = Math.max(hi, target + FIXED_MM);
        }
        hi = Math.min(hi, body - EYEPIECE_MM);
        lo = Math.min(lo, hi);
        return new EyeRelief(Math.clamp(target - m.relief() * STEP_MM, lo, hi), target, lo, hi, lens, authored, relief);
    }

    /** Nearest {@link Mount#relief} of eye position {@code mm}. */
    public int notch(float mm) {
        return Math.clamp(Math.round((target - mm) / STEP_MM), min(), max());
    }

    /** {@link Mount#relief} range; 0 always inside. */
    public int min() {
        return Math.min(0, (int) Math.ceil((target - hi) / STEP_MM));
    }

    public int max() {
        return Math.max(0, (int) Math.floor((target - lo) / STEP_MM));
    }

    /** Relative relief error at eye position {@code mm}. */
    public float error(float mm) {
        return relief <= 0 ? 0 : Math.abs(mm - target) / relief;
    }

    public Grade grade(float mm) {
        float e = error(mm);
        return e <= OPTIMAL ? Grade.OPTIMAL : e <= GOOD ? Grade.GOOD : Grade.BAD;
    }

    private static Vector3f face(GunDef gun, GunState s, @Nullable String railId) {
        GunDef.Rail r = railId == null ? null : gun.rails().get(railId);
        if (r != null && r.eye() != null) {
            SemanticInterface rail = gun.semanticRig().interfaceById(railId);
            Vector3f start = at(rail, RigRole.RAIL_START);
            return at(rail, RigRole.RAIL_END).sub(start).mul(r.eye() / gun.railLengthMm(railId)).add(start);
        }
        Vector3f cheek = gun.semanticRig().require(RigRole.CHEEK).referenceTransform().getTranslation(new Vector3f());
        if (s.cheek() > 0 && gun.cheekNotches() > 1) {
            cheek.lerp(gun.semanticRig().require(RigRole.CHEEK_END).referenceTransform().getTranslation(new Vector3f()),
                    Math.min(s.cheek(), gun.cheekNotches() - 1) * GunDef.Rail.PITCH_MM / gun.cheekLengthMm());
        }
        return cheek;
    }

    private static Vector3f at(SemanticInterface i, RigRole role) {
        return i.require(role).referenceTransform().getTranslation(new Vector3f());
    }

    /** Body rear of the mount at {@code path}. */
    private static float rear(GunDef gun, GunState s, List<Slot> path, Vector3f face, Vector3f forward, float mm) {
        AttachmentDef a = Tree.mount(s.attachments(), path).def();
        Vector3f foot = MountChain.frame(gun, s, path)
                .transformPosition(a.mountFrame().getTranslation(new Vector3f()));
        return along(foot, face, forward, mm)
                - a.mountRearMm(Tree.metresPerUnit(gun, s.attachments(), path.subList(0, path.size() - 1)));
    }

    /** Slot of the raised add-on magnifier on gun rail {@code rail}; null none. */
    @Nullable
    private static Slot magnifier(GunDef gun, GunState s, @Nullable String rail) {
        if (!s.magnifier() || rail == null) {
            return null;
        }
        for (var e : s.attachments().entrySet()) {
            GunDef.SlotDef sd = gun.slots().get(e.getKey());
            if (e.getValue().def().slot().equals(Slot.MAGNIFIER) && sd != null && rail.equals(sd.rail())) {
                return e.getKey();
            }
        }
        return null;
    }

    private static float along(Vector3f p, Vector3f from, Vector3f forward, float mm) {
        return p.sub(from).dot(forward) * mm;
    }
}
