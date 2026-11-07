"""Settled 1P hold of the player arms, view space (glTF axes, m): port of MotionTraceTest.View (WeaponPose hip / ADS
placement, no sprint / tilt / sway / recoil), wflib ArmViewPose.solve (held Bend), ForearmTwist, PlayerArms.joints.
Parity gate: tools/test_armsolve.py against MotionTraceTest traces."""
from __future__ import annotations

from dataclasses import dataclass, field
import math

import numpy as np

# ArmViewPose
SHOULDER = np.array([0.18, -0.20, 0.13])
STANCE_RIGHT_HIP = np.array([0.16, -0.20, 0.30])
STANCE_RIGHT_ADS = np.array([0.11, -0.18, 0.32])
STANCE_LEFT_HIP = np.array([-0.18, -0.20, 0.10])
STANCE_LEFT_ADS = np.array([-0.18, -0.20, 0.08])
MAX_REACH = 0.995
RIGHT_POLE = np.array([0.6, -1.0, 0.2])
LEFT_POLE = np.array([-0.6, -1.0, 0.2])
BEND_TAU = 0.05
BEND_RELAX_TAU = 1.0
BEND_LOCK = math.radians(30)
BEND_SPEED = math.radians(600)
HAND_AXIS_MIN = math.sin(math.radians(3))
HINT_CONE = math.radians(30)
HINT_AXIS_FULL = math.sin(math.radians(10))
ELBOW_HOLD = math.radians(45)
# ArmLimits.DEFAULT, rad
ELBOW_IN, ELBOW_OUT, TWIST = math.radians(60), math.radians(150), math.radians(120)
# ForearmTwist
TURN = 2 * math.pi
WIND_HOLD = math.radians(210)
UNWIND = TURN / 0.6
SWING_SURE, SWING_LOST = math.radians(90), math.radians(150)
# PlayerArms
TWISTS = 6
# WeaponPose / ViewmodelRenderer
STAND = np.array([0.12, -0.07, 0.19])
PISTOL = np.array([0.18, -0.19, -0.42])
HIP_OFFSET_MAX = 0.1
PISTOL_REACH = 0.92
# s per settle step, steps: Bend converges in ~5 BEND_RELAX_TAU, winding in 0.6 s per turn
SETTLE_DT, SETTLE_STEPS = 0.1, 60


@dataclass
class Limits:
    elbow_in: float = ELBOW_IN
    elbow_out: float = ELBOW_OUT
    twist: float = TWIST

    @staticmethod
    def of(definition: dict) -> 'Limits':
        """Gun def `pose.arms` (deg), DefParser defaults."""
        arms = (definition.get('pose') or {}).get('arms') or {}
        return Limits(math.radians(arms.get('elbowIn', 60)), math.radians(arms.get('elbowOut', 150)),
                      math.radians(arms.get('twist', 120)))


@dataclass
class Bend:
    dir: np.ndarray = field(default_factory=lambda: np.zeros(3))
    set: bool = False


@dataclass
class Twist:
    roll: float = 0.0
    winding: float = 0.0
    target: float = 0.0
    base: float = 0.0
    started: bool = False

    def update(self, twist, swing, limit, dt):
        if not self.started:
            self.started = True
            self.roll = math.remainder(twist, TURN)
        else:
            sure = min(max((SWING_LOST - swing) / (SWING_LOST - SWING_SURE), 0.0), 1.0)
            self.roll += sure * sure * (3 - 2 * sure) * math.remainder(twist - self.roll, TURN)
        if abs(self.roll - self.target) > WIND_HOLD:
            self.target = math.floor(self.roll / TURN + 0.5) * TURN
        step = UNWIND * dt
        self.winding += min(max(self.target - self.winding, -step), step)
        off = self.roll - self.winding
        self.base = self.winding + off - min(max(off, -limit), limit)


def shoulder(left: bool) -> np.ndarray:
    return SHOULDER * (-1 if left else 1, 1, 1)


def stance(left: bool, ads: float) -> np.ndarray:
    hip, aim = (STANCE_LEFT_HIP, STANCE_LEFT_ADS) if left else (STANCE_RIGHT_HIP, STANCE_RIGHT_ADS)
    return hip + (aim - hip) * ads


def rest_shoulder(left: bool, ads: float, pistol: bool) -> np.ndarray:
    return shoulder(left) if pistol else stance(left, ads)


def _cross(a, b):
    """np.cross: ~25 us per 3-vector call (axis handling) => settle loop bound by it."""
    return np.array([a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]])


def _unit(v):
    return v / np.linalg.norm(v)


def _rotation_to(a, b):
    """Minimal rotation taking unit a onto unit b (JOML rotationTo), 3x3."""
    a, b = _unit(a), _unit(b)
    c = float(np.dot(a, b))
    axis = _cross(a, b)
    s = np.linalg.norm(axis)
    if s < 1e-12:
        if c > 0:
            return np.eye(3)
        axis = _unit(_cross(a, (1.0, 0, 0) if abs(a[0]) < 0.9 else (0, 1.0, 0)))
        return 2 * np.outer(axis, axis) - np.eye(3)
    axis = axis / s
    k = np.array([[0, -axis[2], axis[1]], [axis[2], 0, -axis[0]], [-axis[1], axis[0], 0]])
    return np.eye(3) + s * k + (1 - c) * k @ k


def _rotate_y(angle):
    c, s = math.cos(angle), math.sin(angle)
    m = np.eye(4)
    m[0, 0], m[0, 2], m[2, 0], m[2, 2] = c, s, -s, c
    return m


def _translate_y(y):
    m = np.eye(4)
    m[1, 3] = y
    return m


@dataclass
class Solved:
    twist: float
    upper: np.ndarray
    lower: np.ndarray
    elbow: np.ndarray
    shoulder: np.ndarray


def solve(wrist, hand, shoulder_at, pole, hinted, l1, l2, min_reach=0.0, max_reach=MAX_REACH, state=None, dt=0.0,
          limits=Limits()) -> Solved:
    """ArmViewPose.solve: {@code hand} 3x3 hand frame (+Y forearm -> fist) or None; {@code state} Bend or None."""
    wrist, sh, pole = np.asarray(wrist, float), np.asarray(shoulder_at, float).copy(), np.asarray(pole, float)
    direction = wrist - sh
    d = np.linalg.norm(direction)
    direction = np.array([0.0, 0, -1]) if d < 1e-6 else direction / d
    reach = min(max(d, max(abs(l1 - l2) + 1e-4, (l1 + l2) * min_reach)), (l1 + l2) * max_reach)
    if reach != d:
        sh = wrist - reach * direction
    along = (l1 * l1 - l2 * l2 + reach * reach) / (2 * reach)
    bend = math.sqrt(max(l1 * l1 - along * along, 0.0))
    perp = pole - np.dot(pole, direction) * direction
    if np.dot(perp, perp) < 1e-10:
        perp = np.array([direction[1], -direction[0], 0.0])
    perp = _unit(perp)
    lat = _cross(perp, direction) * (-1 if pole[0] < 0 else 1)
    rate, held, start = 1.0, state is not None and state.set, 0.0
    if held:
        prev = state.dir - np.dot(state.dir, direction) * direction
        if np.dot(prev, prev) > 1e-10:
            start = math.atan2(np.dot(prev, lat), np.dot(prev, perp))
    to = 0.0
    if hand is not None:
        t = -l2 * hand[:, 1] + wrist - sh
        t = t - np.dot(t, direction) * direction
        guess = np.linalg.norm(t)
        if guess > l2 * HAND_AXIS_MIN:
            rate *= min(1.0, guess / max(bend, 1e-6))
            to = math.atan2(np.dot(t, lat), np.dot(t, perp))
        elif not hinted:
            rate, to = 0.0, start
        if hinted:
            to = _hint_target(to, guess / l2)
    inward, outward = limits.elbow_in, limits.elbow_out
    if not hinted and (to < -inward or to > outward):
        far = (outward + 2 * math.pi - inward) / 2
        past = (to + 2 * math.pi if to < -inward else to) - far
        to = ((-inward if abs(start + inward) < abs(start - outward) else outward) if abs(past) < ELBOW_HOLD
              else -inward if past > 0 else outward)
    if held:
        lock = min(max(2 * abs(to - start) / BEND_LOCK - 1, 0.0), 1.0)
        rate *= 1 - math.exp(-dt / (BEND_RELAX_TAU + (BEND_TAU - BEND_RELAX_TAU) * lock * lock * (3 - 2 * lock)))
    turn = (to - start) * rate
    if held:
        turn = min(max(turn, -BEND_SPEED * dt), BEND_SPEED * dt)
    angle = start + turn
    perp = math.cos(angle) * perp + math.sin(angle) * lat
    if state is not None:
        state.dir, state.set = perp.copy(), True
    elbow = sh + along * direction + bend * perp
    forearm = _unit(wrist - elbow)
    upper_axis = _unit(elbow - sh)
    out = perp * (along / l1) - direction * (bend / l1)
    hinge = _cross(upper_axis, out)
    upper = np.eye(4)
    upper[:3, 0], upper[:3, 1], upper[:3, 2], upper[:3, 3] = hinge, upper_axis, out, sh
    lower = np.eye(4)
    lower[:3, 0], lower[:3, 1], lower[:3, 2], lower[:3, 3] = hinge, forearm, _cross(hinge, forearm), elbow
    if hand is None:
        return Solved(0.0, upper, lower, elbow, sh)
    x = (_rotation_to(hand[:, 1], forearm) @ hand)[:, 0]
    twist = math.atan2(np.dot(_cross(hinge, x), forearm), np.dot(hinge, x))
    return Solved(twist, upper, lower, elbow, sh)


def _hint_target(to, tilt):
    a, half = abs(to), math.pi / 2
    t = min(max((tilt - HAND_AXIS_MIN) / (HINT_AXIS_FULL - HAND_AXIS_MIN), 0.0), 1.0)
    return math.copysign(min(a, HINT_CONE) if a <= half else HINT_CONE * (2 - a / half), to) * t * t * (3 - 2 * t)


def swing(hand, lower) -> float:
    """ArmViewPose.swing, rad."""
    if hand is None:
        return 0.0
    a, b = _unit(hand[:, 1]), _unit(lower[:3, 1])
    return math.atan2(np.linalg.norm(_cross(a, b)), np.dot(a, b))


def joints(upper, lower, roll, base, forearm) -> dict:
    """PlayerArms.joints: upper, lower, twist1..5, fist."""
    out = {'upper': upper @ _rotate_y(base), 'lower': lower @ _rotate_y(base)}
    for k in range(1, TWISTS):
        out[f'twist{k}'] = lower @ _translate_y(forearm * k / TWISTS) @ _rotate_y(base + (roll - base) * k / TWISTS)
    out['fist'] = lower @ _translate_y(forearm) @ _rotate_y(roll)
    return out


def view(cheek, butt, mpu, pocket, ads, grip=None) -> np.ndarray:
    """Model (glTF units) -> view (m), WeaponPose.ads + pose at {@code ads} without sprint / tilt / sway / recoil;
    {@code grip} (model) seats a pistol by its hand contact."""
    p_ads = np.diag([mpu, mpu, mpu, 1.0])
    p_ads[:3, 3] = -mpu * np.asarray(cheek, float)
    butt_ads = p_ads[:3, :3] @ butt + p_ads[:3, 3]
    h = 1 - ads
    if grip is None:
        d = h * np.array([pocket[0], pocket[1], pocket[2] - butt_ads[2]])
    else:
        anchor = p_ads[:3, :3] @ grip + p_ads[:3, 3]
        d = h * (pocket - anchor)
    out = p_ads.copy()
    out[:3, 3] += d
    return out


def pocket(pistol, hip_offset) -> np.ndarray:
    return (PISTOL if pistol else STAND) + np.clip(np.asarray(hip_offset, float), -HIP_OFFSET_MAX, HIP_OFFSET_MAX)


@dataclass
class Arm:
    """One settled arm, view space: joint globals by `arm_<side>_<joint>` name + solver diagnostics."""
    joints: dict
    elbow: np.ndarray
    shoulder: np.ndarray
    wrist: np.ndarray
    twist: float
    roll: float
    base: float
    swing: float
    hinted: bool


def settle(wrist, hand, left, hint, sh, l1, l2, min_reach=0.0, limits=Limits()) -> Arm:
    """Arm held still SETTLE_STEPS x SETTLE_DT from an unset Bend (game: ~5 s after the hold is reached);
    {@code hint}: elbow hint, view space, or None; {@code sh}: `rest_shoulder`."""
    pole = hint - sh if hint is not None else LEFT_POLE if left else RIGHT_POLE
    bend, twist = Bend(), Twist()
    dt = 0.0
    for _ in range(SETTLE_STEPS):
        before = bend.dir.copy()
        solved = solve(wrist, hand, sh, pole, hint is not None, l1, l2, min_reach, MAX_REACH, bend, dt, limits)
        sw = swing(hand, solved.lower)
        twist.update(solved.twist, sw, limits.twist, dt)
        if dt and np.linalg.norm(bend.dir - before) < 1e-6 and twist.winding == twist.target:
            break
        dt = SETTLE_DT
    side = 'left' if left else 'right'
    named = {f'arm_{side}_{k}': m for k, m in joints(solved.upper, solved.lower, twist.roll, twist.base, l2).items()}
    return Arm(named, solved.elbow, solved.shoulder, np.asarray(wrist, float), solved.twist, twist.roll, twist.base,
               sw, hint is not None)
