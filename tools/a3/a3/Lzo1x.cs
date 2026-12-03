namespace AnimImport.A3;

/// <summary>LZO1x decompressor; the stream carries no length, so the caller names the output size.</summary>
public static class Lzo1x {
    /// <summary>Decompresses the stream at <paramref name="position"/> to exactly <paramref name="length"/> bytes; <paramref name="position"/> ends after the end marker when one follows.</summary>
    public static byte[] Decompress(byte[] src, ref int position, int length) {
        var dst = new byte[length];
        int ip = position, op = 0;
        int t = src[ip++];
        int state = 0;

        if (t > 17) {
            t -= 17;
            Literals(src, ref ip, dst, ref op, t);
            state = t >= 4 ? 4 : t;
            t = src[ip++];
        }

        while (true) {
            if (t < 16) {
                if (state == 0) {
                    if (t == 0) {
                        while (src[ip] == 0) {
                            t += 255;
                            ip++;
                        }

                        t += 15 + src[ip++];
                    }

                    Literals(src, ref ip, dst, ref op, t + 3);
                    state = 4;
                    t = src[ip++];

                    continue;
                }

                if (state < 4) {
                    Copy(dst, ref op, 1 + (t >> 2) + (src[ip++] << 2), 2);
                }
                else {
                    Copy(dst, ref op, 1 + 0x800 + (t >> 2) + (src[ip++] << 2), 3);
                }

                state = t & 3;
            }
            else if (t >= 64) {
                Copy(dst, ref op, 1 + ((t >> 2) & 7) + (src[ip++] << 3), (t >> 5) + 1);
                state = t & 3;
            }
            else if (t >= 32) {
                int run = t & 31;

                if (run == 0) {
                    while (src[ip] == 0) {
                        run += 255;
                        ip++;
                    }

                    run += 31 + src[ip++];
                }

                int v = src[ip] | (src[ip + 1] << 8);

                ip += 2;
                Copy(dst, ref op, 1 + (v >> 2), run + 2);
                state = v & 3;
            }
            else {
                int run = t & 7;

                if (run == 0) {
                    while (src[ip] == 0) {
                        run += 255;
                        ip++;
                    }

                    run += 7 + src[ip++];
                }

                int v = src[ip] | (src[ip + 1] << 8);

                ip += 2;

                int distance = ((t & 8) << 11) + (v >> 2);

                if (distance == 0) {
                    break;
                }

                Copy(dst, ref op, distance + 0x4000, run + 2);
                state = v & 3;
            }

            if (state != 0) {
                Literals(src, ref ip, dst, ref op, state);
            }

            if (op == length) {
                if (ip + 2 < src.Length && src[ip] == 0x11 && src[ip + 1] == 0 && src[ip + 2] == 0) {
                    ip += 3;
                }

                break;
            }

            t = src[ip++];
        }

        if (op != length) {
            throw new InvalidDataException($"LZO output {op} of {length}");
        }

        position = ip;

        return dst;
    }

    private static void Literals(byte[] src, ref int ip, byte[] dst, ref int op, int count) {
        Buffer.BlockCopy(src, ip, dst, op, count);
        ip += count;
        op += count;
    }

    private static void Copy(byte[] dst, ref int op, int distance, int count) {
        int from = op - distance;

        for (int i = 0; i < count; i++) {
            dst[op++] = dst[from++];
        }
    }
}
