"""Coordinate-basis normalization shared by offline motion extraction and pack validation."""
import numpy as np


AXIS_VECTORS = {
    '+X': np.array([1.0, 0.0, 0.0]), '-X': np.array([-1.0, 0.0, 0.0]),
    '+Y': np.array([0.0, 1.0, 0.0]), '-Y': np.array([0.0, -1.0, 0.0]),
    '+Z': np.array([0.0, 0.0, 1.0]), '-Z': np.array([0.0, 0.0, -1.0]),
}
CANONICAL_RIGHT = np.array([1.0, 0.0, 0.0])
CANONICAL_UP = np.array([0.0, 1.0, 0.0])
CANONICAL_FORWARD = np.array([0.0, 0.0, -1.0])


def source_to_canonical_basis(source_forward_axis, source_up_axis):
    """Return the proper rotation mapping explicit source axes to MineAssault +X/+Y/-Z axes."""
    if source_forward_axis not in AXIS_VECTORS or source_up_axis not in AXIS_VECTORS:
        raise ValueError('source forward/up must be one of +X, -X, +Y, -Y, +Z, -Z')
    source_forward = AXIS_VECTORS[source_forward_axis]
    source_up = AXIS_VECTORS[source_up_axis]
    if abs(float(np.dot(source_forward, source_up))) > 1e-6:
        raise ValueError('source forward and up axes must be perpendicular')
    source_right = np.cross(source_forward, source_up)
    source_basis = np.column_stack((source_right, source_up, source_forward))
    canonical_basis = np.column_stack((CANONICAL_RIGHT, CANONICAL_UP, CANONICAL_FORWARD))
    conversion = canonical_basis @ source_basis.T
    if not np.allclose(conversion.T @ conversion, np.eye(3), atol=1e-6) \
            or not np.isclose(np.linalg.det(conversion), 1.0, atol=1e-6):
        raise ValueError('source axes do not define a right-handed orthonormal basis')
    return conversion


def canonicalize_delta(source_delta, source_to_canonical):
    """Express an affine source-axis delta in the canonical motion frame: C * D * inverse(C)."""
    change = np.eye(4, dtype=np.float64)
    change[:3, :3] = source_to_canonical
    return change @ source_delta @ change.T
