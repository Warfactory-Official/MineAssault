package com.wf.mineassault.pack;

import java.util.Arrays;

/** AHF animation GLB of a pose set ({@code assets/<ns>/animations/<path>.glb}); content equality for reload diffs. */
public record PoseFile(byte[] glb) {

    @Override
    public boolean equals(Object o) {
        return o instanceof PoseFile f && Arrays.equals(glb, f.glb);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(glb);
    }

    @Override
    public String toString() {
        return "PoseFile[" + glb.length + " B]";
    }
}
