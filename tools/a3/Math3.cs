namespace AnimImport;

public readonly record struct V(double X, double Y, double Z) {
    public static readonly V Zero = new(0, 0, 0);
    public static V operator +(V a, V b) => new(a.X + b.X, a.Y + b.Y, a.Z + b.Z);
    public static V operator -(V a, V b) => new(a.X - b.X, a.Y - b.Y, a.Z - b.Z);
    public static V operator *(V a, double s) => new(a.X * s, a.Y * s, a.Z * s);
    public static V operator -(V a) => new(-a.X, -a.Y, -a.Z);
    public double Dot(V b) => X * b.X + Y * b.Y + Z * b.Z;
    public V Cross(V b) => new(Y * b.Z - Z * b.Y, Z * b.X - X * b.Z, X * b.Y - Y * b.X);
    public double Length => Math.Sqrt(Dot(this));
    public V Normalized() => Length is > 1e-12 and var l ? this * (1 / l) : Zero;
}

/// <summary>Hamilton quaternion; <c>a * b</c> applies b first.</summary>
public readonly record struct Q(double X, double Y, double Z, double W) {
    public static readonly Q Identity = new(0, 0, 0, 1);

    public static Q AngleAxis(double radians, V axis) {
        var a = axis.Normalized();
        double s = Math.Sin(radians / 2);

        return new Q(a.X * s, a.Y * s, a.Z * s, Math.Cos(radians / 2));
    }

    public static Q Rx(double r) => AngleAxis(r, new V(1, 0, 0));
    public static Q Ry(double r) => AngleAxis(r, new V(0, 1, 0));
    public static Q Rz(double r) => AngleAxis(r, new V(0, 0, 1));

    public static Q operator *(Q a, Q b) => new(
        a.W * b.X + a.X * b.W + a.Y * b.Z - a.Z * b.Y,
        a.W * b.Y - a.X * b.Z + a.Y * b.W + a.Z * b.X,
        a.W * b.Z + a.X * b.Y - a.Y * b.X + a.Z * b.W,
        a.W * b.W - a.X * b.X - a.Y * b.Y - a.Z * b.Z);

    public Q Conjugate => new(-X, -Y, -Z, W);

    public Q Normalized() {
        double l = Math.Sqrt(X * X + Y * Y + Z * Z + W * W);

        return new Q(X / l, Y / l, Z / l, W / l);
    }

    public V Rotate(V v) {
        var u = new V(X, Y, Z);
        var t = u.Cross(v) * 2;

        return v + t * W + u.Cross(t);
    }

    /// <summary>Shortest-arc angle, radians in [0, pi].</summary>
    public double Angle => 2 * Math.Atan2(Math.Sqrt(X * X + Y * Y + Z * Z), Math.Abs(W));

    public Q Shortest => W < 0 ? new Q(-X, -Y, -Z, -W) : this;

    /// <summary>The rotation about the same axis by <paramref name="s"/> times the angle.</summary>
    public Q Scaled(double s) {
        var q = Shortest;
        double sin = Math.Sqrt(q.X * q.X + q.Y * q.Y + q.Z * q.Z);

        if (sin < 1e-12) {
            return Identity;
        }

        double angle = 2 * Math.Atan2(sin, q.W);

        return AngleAxis(angle * s, new V(q.X, q.Y, q.Z));
    }

    /// <summary>Mirror across the YZ plane.</summary>
    public Q MirrorX => new(X, -Y, -Z, W);

    public static Q FromBasis(V x, V y, V z) {
        double m00 = x.X, m01 = y.X, m02 = z.X, m10 = x.Y, m11 = y.Y, m12 = z.Y, m20 = x.Z, m21 = y.Z, m22 = z.Z;
        double tr = m00 + m11 + m22;
        Q q;

        if (tr > 0) {
            double s = Math.Sqrt(tr + 1) * 2;
            q = new Q((m21 - m12) / s, (m02 - m20) / s, (m10 - m01) / s, 0.25 * s);
        }
        else if (m00 > m11 && m00 > m22) {
            double s = Math.Sqrt(1 + m00 - m11 - m22) * 2;
            q = new Q(0.25 * s, (m01 + m10) / s, (m02 + m20) / s, (m21 - m12) / s);
        }
        else if (m11 > m22) {
            double s = Math.Sqrt(1 + m11 - m00 - m22) * 2;
            q = new Q((m01 + m10) / s, 0.25 * s, (m12 + m21) / s, (m02 - m20) / s);
        }
        else {
            double s = Math.Sqrt(1 + m22 - m00 - m11) * 2;
            q = new Q((m02 + m20) / s, (m12 + m21) / s, 0.25 * s, (m10 - m01) / s);
        }

        return q.Normalized();
    }
}
