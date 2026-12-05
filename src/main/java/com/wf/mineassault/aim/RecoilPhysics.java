package com.wf.mineassault.aim;

import com.wf.mineassault.attach.AttachmentItem;
import com.wf.mineassault.gun.BarrelVelocity;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.Round;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.RecoilDef;
import com.wf.wflib.ammo.api.Calibre;
import com.wf.wflib.ammo.api.CalibreKind;
import com.wf.wflib.recoil.api.RecoilCurves;
import com.wf.wflib.recoil.api.RecoilProfile;
import com.wf.wflib.recoil.api.RecoilProfile.CurveKey;
import com.wf.wflib.recoil.api.RecoilResponse;
import com.wf.wflib.round.api.KineticPreset;
import net.minecraft.core.Holder;
import net.minecraft.world.item.Item;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Gun recoil from physics (memory ma-recoil-physics): {@code J = (m_p + k C) v} (SAAMI / Burns ARL-CR-692), device
 * cancels a share of the post-exit gas; force-time pulse from the mechanism (early pulse, carrier stroke, bottoming
 * spike, return slam); torque {@code F d - F_jet l} about the contact (butt / grip / mount); human spring
 * {@code I theta'' + c theta' + k theta = tau}, {@code I = ratio M l^2 + I_arm}. Built once per def at link for its
 * reference shot; per-shot {@link #shotFactor} scales by impulse and loaded mass. Weapon share of the transient = flip
 * (weapon-only), the rest + residual climb = camera.
 * <p>Calibration (shoulder): M16A4 3-round burst at 800 rpm standing -> vertical spread 17.6 mil (HEL TN 8-74);
 * check AKM slant comp / bare AK-47 = 0.83 (field R50 vertical 64 / 76 cm).
 */
public final class RecoilPhysics {
    /** Powder charge g per calibre path (SAAMI / Burns / Wikipedia free recoil; 9x39, 7.62x54R, .45 estimates). */
    static final Map<String, Float> CHARGE_G = Map.ofEntries(
            Map.entry("5.56x45", 1.7F), Map.entry("5.45x39", 1.5F), Map.entry("5.8x42", 1.7F),
            Map.entry("7.62x39", 1.6F), Map.entry("7.62x33", 0.9F), Map.entry("7.92x33", 1.6F),
            Map.entry("7.62x51", 3.0F), Map.entry("7.62x54r", 3.1F), Map.entry("7.62x63", 3.3F),
            Map.entry("7.92x57", 3.0F), Map.entry("7.7x56r", 3.0F), Map.entry("6.8x51", 3.0F),
            Map.entry("9.3x64", 4.5F), Map.entry("8.6x70", 5.5F), Map.entry("12.7x99", 15.2F),
            Map.entry("12.7x108", 17F), Map.entry("12.7x33", 1.2F), Map.entry("11.43x23", 0.35F),
            Map.entry("9x19", 0.39F), Map.entry("9x18", 0.25F), Map.entry("9x39", 0.7F), Map.entry("4.6x30", 0.5F),
            Map.entry("5.7x28", 0.45F), Map.entry("7.62x25", 0.5F), Map.entry("7.65x17", 0.2F),
            Map.entry("7.65x20", 0.25F), Map.entry("8x22", 0.3F), Map.entry("9x33r", 1.0F),
            Map.entry("11.43x33r", 2.5F), Map.entry("14.5x114", 22F), Map.entry("20x82", 25F),
            Map.entry("25x59b", 30F), Map.entry("13.9x99b", 13F), Map.entry("13.2x92sr", 13F),
            Map.entry("12.7x55", 2.5F), Map.entry("20x138b", 43F), Map.entry("20x110", 31F),
            Map.entry("40x53", 4F), Map.entry("40x46", 0.33F), Map.entry("12ga", 1.8F), Map.entry("23x75r", 3F));
    /** Unknown calibre: charge = case volume (cylinder of case dia, body length) x this g/mm^3 x fill by kind. */
    static final float POWDER_G_PER_MM3 = 0.00085F;
    /** Shotshell wad, kg, on multi-pellet loads. */
    static final float WAD_KG = 0.003F;
    /** Recoilless launcher: residual rearward share of the projectile momentum. */
    static final float RECOILLESS_SHARE = 0.015F;

    /** {@code k} bare gas factor; {@code eps} share of post-exit gas momentum cancelled; jets / J at the muzzle. */
    record DeviceParams(float eps, float vertical, float lateral) {
    }

    static DeviceParams device(GunDef.Device d) {
        return switch (d) {
            case BARE -> new DeviceParams(0, 0, 0);
            case FLASH_HIDER -> new DeviceParams(0.32F, 0.003F, 0);
            case BOOSTER -> new DeviceParams(0.1F, 0, 0);
            case SLANT_COMP -> new DeviceParams(0.25F, 0.009F, 0.005F);
            case AK74_BRAKE -> new DeviceParams(0.9F, 0.004F, 0);
            case BRAKE -> new DeviceParams(0.7F, 0, 0);
            case BIG_BRAKE -> new DeviceParams(1.1F, 0, 0);
            case SUPPRESSOR -> new DeviceParams(0.5F, 0, 0);
        };
    }

    /**
     * Early share of J over {@code early} s; carrier {@code kg} at {@code speed} m/s bottoms after {@code stroke} s. All
     * after {@code delay} s: recoiling group free in its housing (AN-94: buffer hit after burst round 2 @ 1800 rpm).
     */
    record MechParams(float earlyShare, float early, float stroke, float carrierKg, float carrierSpeed,
                      boolean bottoms, float delay) {
        MechParams(float earlyShare, float early, float stroke, float carrierKg, float carrierSpeed, boolean bottoms) {
            this(earlyShare, early, stroke, carrierKg, carrierSpeed, bottoms, 0);
        }
    }

    static MechParams mechanism(GunDef.Mechanism m) {
        return switch (m) {
            case MANUAL, RECOILLESS -> new MechParams(1, 0.002F, 0, 0, 0, false);
            case REVOLVER -> new MechParams(1, 0.0015F, 0, 0, 0, false);
            case LONG_STROKE -> new MechParams(0.6F, 0.002F, 0.035F, 0.45F, 5.5F, true);
            case SHORT_STROKE -> new MechParams(0.65F, 0.002F, 0.03F, 0.35F, 5F, true);
            case DIRECT_GAS -> new MechParams(0.7F, 0.002F, 0.03F, 0.33F, 5F, true);
            case DELAYED -> new MechParams(0.5F, 0.002F, 0.035F, 0.4F, 5F, true);
            case BLOWBACK -> new MechParams(0.4F, 0.0015F, 0.03F, 0.5F, 4.5F, true);
            case SHORT_RECOIL -> new MechParams(0.5F, 0.0015F, 0.02F, 0.25F, 6F, true);
            case GAS_PISTOL -> new MechParams(0.6F, 0.0015F, 0.025F, 0.35F, 5F, true);
            case LONG_RECOIL -> new MechParams(0.2F, 0.002F, 0.06F, 0, 0, false);
            case BALANCED -> new MechParams(0.65F, 0.002F, 0.03F, 0, 0, false);
            case SHIFTED_PULSE -> new MechParams(0.25F, 0.002F, 0.06F, 0, 0, false, 0.04F);
        };
    }

    /**
     * Shooter: stiffness N m/rad, damping N m s/rad, arm inertia kg m^2, residual climb share of the peak (uncorrected:
     * the mouse is the hold; field data = RecoilPhysicsTest.FIELD_RESIDUAL), lateral
     * contact offset m (right of the bore => right drift), weapon share of the transient, yaw scatter x peak climb,
     * gun inertia {@code I = ratio M l^2} (fit over the default models' meshes: shoulder median 0.256, pistol 0.328),
     * recovery delay s / rate 1/s / pulled share, viewmodel kick m, roll deg, camera shake deg per m/s recoil
     * velocity. Shoulder kick 0.012 = 1.4x 0.0086 (user 2026-12-05: TACZ reads stronger; 1.7x + 2.5x stack cap =>
     * AKM 5.2 cm hip "excessive"; TACZ AK-47 ~3 cm held).
     */
    record HumanParams(float k, float c, float armInertia, float residual, float lateral, float weaponShare,
                       float scatter, float inertiaRatio, float recoveryDelay, float recoveryRate, float pull,
                       float kickPerVelocity, float rollPerVelocity, float shakePerVelocity) {
    }

    static HumanParams human(GunDef.Brace h) {
        return switch (h) {
            case SHOULDER -> new HumanParams(353.1F, 14.1F, 0.10F, 0.6F, 0.02F, 0.75F, 0.8F, 0.26F, 0.12F, 2.5F, 0F,
                    0.012F, 1.04F, 0.38F);
            case PISTOL -> new HumanParams(45F, 0.8F, 0.02F, 0.1F, 0.005F, 0.8F, 0.5F, 0.33F, 0.08F, 6F, 0.9F,
                    0.003F, 0.25F, 0.2F);
            case MOUNTED -> new HumanParams(3000F, 200F, 0.5F, 0.05F, 0, 0.2F, 0.3F, 0.26F, 0.1F, 8F, 1F, 0.002F,
                    0.3F, 0.1F);
        };
    }

    static final float DT = 0.0005F, T_END = 0.6F;
    /** Profile keys: {@code KEYS} times {@code SPAN (k / (KEYS - 1))^1.5} (dense early). */
    static final int KEYS = 32;
    static final float SPAN = 0.45F;
    /** Camera trails the weapon by this, s. */
    static final float LAG = 0.03F;
    /** Shot-to-shot camera pitch spread, +- share. */
    static final float PITCH_SPREAD = 0.4F;
    /** Contact geometry when the rig lacks roles, m: bore height, contact -> muzzle. */
    static final float DEFAULT_D = 0.045F, DEFAULT_L_SHOULDER = 0.8F, DEFAULT_L_PISTOL = 0.15F;
    /** Bore height floor, m: rigs with the contact at / over the bore (lahti_l39, spg9, kord) would dip or not rise. */
    static final float MIN_D = 0.015F;
    /** Pistol kick decay s: quicker return than the shoulder default. */
    static final float PISTOL_KICK_DECAY = 0.05F;
    /** Kick cap x one nominal shot: bursts hold back, spread draws never stack past it. */
    static final float KICK_CAP = 1.2F;
    /** Underbarrel reference host, kg (loaded M4 3.4, AKM 3.9). */
    static final float UNDER_HOST_KG = 3.5F;

    private RecoilPhysics() {
    }

    /** Reference shot: default variant of the gun's first calibre, no attachments. */
    public record Shot(float projectileKg, float speed, float chargeKg, CalibreKind kind) {
    }

    /** Muzzle-side impulse split, N s: rearward total, vertical / lateral jets. */
    record Impulse(float rear, float vertical, float lateral) {
    }

    static float charge(Calibre c) {
        Float g = CHARGE_G.get(c.id().getPath());
        if (g != null) {
            return g / 1000F;
        }
        float r = c.caseMm() / 2 * 0.9F, len = c.caseLengthMm() * 0.85F;
        float fill = switch (c.kind()) {
            case RIFLE -> 0.85F;
            case PISTOL -> 0.45F;
            default -> 0.3F;
        };
        return (float) (Math.PI * r * r * len * POWDER_G_PER_MM3 * fill) / 1000F;
    }

    public static Shot shot(GunDef def, Round rd, KineticPreset preset, float velocityFactor) {
        float m = rd.variant().projectileMassKg() * Math.max(1, rd.pellets()) + (rd.pellets() > 1 ? WAD_KG : 0);
        float v = preset.muzzleSpeed() * 20 * velocityFactor * BarrelVelocity.factor(rd.calibre(), def.barrelMm());
        return new Shot(m, v, charge(rd.calibre()), rd.calibre().kind());
    }

    static Impulse impulse(GunDef.Physics p, Shot s, GunDef.Device fitted) {
        if (p.mechanism() == GunDef.Mechanism.RECOILLESS) {
            return new Impulse(RECOILLESS_SHARE * s.projectileKg() * s.speed(), 0, 0);
        }
        float k = s.kind() == CalibreKind.RIFLE ? 1.75F : 1.5F;
        float gas = s.chargeKg() * s.speed();
        float j = s.projectileKg() * s.speed() + k * gas;
        DeviceParams d = device(fitted);
        return new Impulse(j - d.eps() * (k - 0.5F) * gas, d.vertical() * j, d.lateral() * j);
    }

    /** Bore height over the contact (>= {@link #MIN_D}), contact -> muzzle along the bore; m. */
    record Contact(float d, float l) {
    }

    static Contact contact(GunDef def, GunDef.Brace hold) {
        SemanticRig rig = def.semanticRig();
        RigRole at = hold == GunDef.Brace.PISTOL ? RigRole.GRIP_RIGHT : RigRole.BUTT;
        if (rig == null || !rig.has(at) || !rig.has(RigRole.MUZZLE) || !rig.has(RigRole.BREECH)) {
            return new Contact(DEFAULT_D, hold == GunDef.Brace.PISTOL ? DEFAULT_L_PISTOL : DEFAULT_L_SHOULDER);
        }
        float mpu = def.metresPerUnit();
        Vector3f c = rig.require(at).referenceTransform().getTranslation(new Vector3f()).mul(mpu);
        Vector3f br = rig.require(RigRole.BREECH).referenceTransform().getTranslation(new Vector3f()).mul(mpu);
        Vector3f mz = rig.require(RigRole.MUZZLE).referenceTransform().getTranslation(new Vector3f()).mul(mpu);
        Vector3f axis = new Vector3f(mz).sub(br).normalize();
        Vector3f rel = new Vector3f(c).sub(br);
        Vector3f perp = new Vector3f(rel).sub(new Vector3f(axis).mul(rel.dot(axis)));
        float d = Math.max((float) Math.hypot(perp.y, perp.z), MIN_D);
        float l = Math.abs(new Vector3f(mz).sub(c).dot(axis));
        return new Contact(d, Math.max(l, 0.05F));
    }

    static GunDef.Brace hold(GunDef def) {
        GunDef.Brace h = def.recoil().physics().brace();
        if (h != null) {
            return h;
        }
        if (def.pose().hold() != null) {
            return def.pose().hold() == GunDef.Hold.PISTOL ? GunDef.Brace.PISTOL : GunDef.Brace.SHOULDER;
        }
        SemanticRig rig = def.semanticRig();
        return rig != null && rig.has(RigRole.BUTT) ? GunDef.Brace.SHOULDER : GunDef.Brace.PISTOL;
    }

    /** Rearward force on the gun over {@code t = i DT}, N. */
    static float[] force(MechParams m, float rear) {
        int n = (int) (T_END / DT);
        float[] f = new float[n];
        float early = m.earlyShare() * rear, late = rear - early;
        float spike = m.bottoms() ? Math.min(m.carrierKg() * m.carrierSpeed(), 0.6F * late) : 0;
        float slam = m.bottoms() ? 0.5F * m.carrierKg() * m.carrierSpeed() : 0;
        for (int i = 0; i < n; i++) {
            float t = i * DT - m.delay();
            if (t < 0) {
                continue;
            }
            if (t < m.early()) {
                f[i] += early / m.early();
            }
            if (m.stroke() > 0 && late > 0) {
                if (t >= m.early() && t < m.stroke()) {
                    f[i] += (late - spike) / (m.stroke() - m.early());
                }
                if (spike > 0) {
                    if (t >= m.stroke() && t < m.stroke() + 0.002F) {
                        f[i] += spike / 0.002F;
                    }
                    if (t >= m.stroke() + 0.002F && t < 2 * m.stroke()) {
                        f[i] += slam / (m.stroke() - 0.002F);
                    }
                    if (t >= 2 * m.stroke() && t < 2 * m.stroke() + 0.002F) {
                        f[i] -= slam / 0.002F;
                    }
                }
            }
        }
        return f;
    }

    /** {@code [pitch up, yaw right]} rad per sample, semi-implicit Euler. */
    static float[][] respond(float[] force, Impulse imp, MechParams m, Contact c, HumanParams h, float inertia) {
        int n = force.length;
        float[][] out = new float[2][n];
        float jet = 1 / m.early();
        for (int axis = 0; axis < 2; axis++) {
            float th = 0, w = 0;
            for (int i = 0; i < n; i++) {
                boolean blast = i * DT >= m.delay() && i * DT < m.delay() + m.early();
                float tau = axis == 0
                        ? force[i] * c.d() - (blast ? imp.vertical() * jet * c.l() : 0)
                        : force[i] * h.lateral() - (blast ? imp.lateral() * jet * c.l() : 0);
                w += (tau - h.k() * th - h.c() * w) / inertia * DT;
                th += w * DT;
                out[axis][i] = th;
            }
        }
        return out;
    }

    /** Built profile + viewmodel + resolved physics of {@code def}; {@code ref} null => impulse-free (no calibre). */
    public static GunDef.Recoil link(GunDef def, @Nullable Shot ref, @Nullable RecoilDef character) {
        return link(def, ref, character, hold(def), def.massKg());
    }

    /**
     * Underbarrel {@code weapon}: no mass / rig of its own => fired from a shouldered host of {@link #UNDER_HOST_KG}
     * + the mount's {@code mountKg}; per shot rescaled to the real host ({@link #shotFactor}).
     */
    public static GunDef.Recoil linkUnder(GunDef weapon, float mountKg, @Nullable Shot ref,
                                          @Nullable RecoilDef character) {
        GunDef.Brace b = weapon.recoil().physics().brace();
        return link(weapon, ref, character, b != null ? b : GunDef.Brace.SHOULDER, UNDER_HOST_KG + mountKg);
    }

    private static GunDef.Recoil link(GunDef def, @Nullable Shot ref, @Nullable RecoilDef character,
                                      GunDef.Brace hold, float mass) {
        GunDef.Recoil r = def.recoil();
        GunDef.Physics p = r.physics();
        HumanParams h = human(hold);
        Contact contact = contact(def, hold);
        if (ref == null) {
            return r.linked(p.reference(hold, 0, mass), GunDef.Recoil.UNLINKED,
                    p.visual() != null ? p.visual() : GunDef.Visual.DEFAULT);
        }
        if (!(mass > 0)) {
            throw new IllegalArgumentException(def.id() + ": recoil needs massKg > 0");
        }
        Impulse imp = impulse(p, ref, p.device());
        MechParams m = mechanism(p.mechanism());
        float inertia = h.inertiaRatio() * mass * contact.l() * contact.l() + h.armInertia();
        float[][] resp = respond(force(m, imp.rear()), imp, m, contact, h, inertia);
        float[] theta = resp[0], psi = resp[1];
        int peakAt = 0;
        for (int i = 1; i < theta.length; i++) {
            if (theta[i] > theta[peakAt]) {
                peakAt = i;
            }
        }
        float peak = (float) Math.toDegrees(Math.max(theta[peakAt], 0)) * p.feel();
        float yawPeak = 0;
        for (float y : psi) {
            yawPeak = Math.abs(y) > Math.abs(yawPeak) ? y : yawPeak;
        }
        yawPeak = (float) Math.toDegrees(yawPeak) * p.feel();
        List<CurveKey> unit = character != null && !character.shape().isEmpty() ? normalized(character.shape())
                : simulated(theta, peakAt);
        float w = h.weaponShare(), residual = h.residual() * peak, yawResidual = h.residual() * yawPeak;
        float settle = Math.max(2 * peakAt * DT, 0.1F);
        List<CurveKey> pitch = new ArrayList<>(KEYS), yaw = new ArrayList<>(KEYS), shape = new ArrayList<>(KEYS);
        for (int k = 0; k < KEYS; k++) {
            float t = SPAN * (float) Math.pow(k / (KEYS - 1F), 1.5);
            boolean end = k == KEYS - 1;  // last key is held: transient over, residual only
            float g = end ? 0 : RecoilCurves.curve(unit, 0, t);
            float gl = end ? 0 : RecoilCurves.curve(unit, 0, Math.max(0, t - LAG));
            float s = smooth(t / settle);
            float cam = (1 - w) * peak * gl + residual * s;
            float bias = (1 - w) * yawPeak * gl + yawResidual * s;
            float spread = h.scatter() * ((1 - w) * peak * gl + residual * s);
            pitch.add(new CurveKey(t, cam * (1 - PITCH_SPREAD), cam * (1 + PITCH_SPREAD)));
            yaw.add(new CurveKey(t, bias - spread, bias + spread));
            shape.add(new CurveKey(t, g, g));
        }
        List<CurveKey> drift = new ArrayList<>();
        if (character != null) {
            for (CurveKey key : character.drift()) {
                drift.add(new CurveKey(key.time(), key.min() * residual, key.min() * residual));
            }
        }
        RecoilProfile.Flip flip = new RecoilProfile.Flip(w * peak, w * h.scatter() * peak, shape);
        RecoilProfile built = new RecoilProfile(pitch, yaw, h.recoveryDelay(), h.recoveryRate(), p.wander(), h.pull(),
                flip, drift);
        GunDef.Visual visual = p.visual() != null ? p.visual() : visual(imp.rear() / mass, peak, w, h, hold);
        return r.linked(p.reference(hold, imp.rear(), mass), built, visual);
    }

    /** Weapon response normalized to peak 1, keyed like the profile. */
    static List<CurveKey> simulated(float[] theta, int peakAt) {
        float peak = Math.max(theta[peakAt], 1e-9F);
        List<CurveKey> out = new ArrayList<>(KEYS);
        for (int k = 0; k < KEYS; k++) {
            float t = SPAN * (float) Math.pow(k / (KEYS - 1F), 1.5);
            float g = theta[Math.min(theta.length - 1, Math.round(t / DT))] / peak;
            out.add(new CurveKey(t, g, g));
        }
        return out;
    }

    static List<CurveKey> normalized(List<CurveKey> keys) {
        float peak = 0;
        for (CurveKey k : keys) {
            peak = Math.max(peak, Math.abs(k.min()));
        }
        List<CurveKey> out = new ArrayList<>(keys.size());
        for (CurveKey k : keys) {
            out.add(new CurveKey(k.time(), k.min() / peak, k.min() / peak));
        }
        return out;
    }

    /** Kick / roll / shake sized by recoil velocity, gains per degree of the camera's peak climb. */
    static GunDef.Visual visual(float recoilVelocity, float peak, float w, HumanParams h, GunDef.Brace hold) {
        GunDef.Visual d = GunDef.Visual.DEFAULT;
        float cameraPeak = Math.max((1 - w + h.residual()) * peak, 0.05F);
        float kick = h.kickPerVelocity() * recoilVelocity, roll = h.rollPerVelocity() * recoilVelocity;
        float shake = h.shakePerVelocity() * recoilVelocity;
        GunDef.Visual.Kick k = d.kick();
        boolean pistol = hold == GunDef.Brace.PISTOL;
        RecoilResponse back = pistol
                ? new RecoilResponse(0, new RecoilResponse.Pulse(((RecoilResponse.Pulse) k.back().kernel()).attack(),
                PISTOL_KICK_DECAY), 0) : k.back();
        return new GunDef.Visual(
                new GunDef.Visual.Kick(back.withGain(kick / cameraPeak, KICK_CAP * kick), pistol ? 0.8F : k.rise(),
                        k.tilt()),
                new GunDef.Visual.Roll(d.roll().response().withGain(roll / cameraPeak, 2.5F * roll), d.roll().jitter()),
                d.shake().withGain(shake / cameraPeak, 2.5F * shake));
    }

    private static float smooth(float x) {
        float t = Math.clamp(x, 0, 1);
        return t * t * (3 - 2 * t);
    }

    /**
     * Per-shot factor on the built profile: {@code J / refImpulse x sqrt(refMass / loadedKg)} ({@code I} ~ M at
     * fixed length, impulsive peak ~ 1 / sqrt(I)); a fitted suppressor replaces the built-in device. {@code loadedKg}:
     * whole carried gun after the shot (underbarrel => its host).
     */
    public static float shotFactor(GunDef def, GunState s, Round rd, KineticPreset preset, float velocityFactor,
                                   float loadedKg) {
        GunDef.Physics p = def.recoil().physics();
        if (p.refImpulse() <= 0) {
            return 1;
        }
        GunDef.Device device = p.device();
        for (Holder<Item> a : s.fitted()) {
            if (a.value() instanceof AttachmentItem ai && ai.def().suppressor()) {
                device = GunDef.Device.SUPPRESSOR;
            }
        }
        float j = impulse(p, shot(def, rd, preset, velocityFactor), device).rear();
        return j / p.refImpulse() * (float) Math.sqrt(p.refMassKg() / loadedKg);
    }
}
