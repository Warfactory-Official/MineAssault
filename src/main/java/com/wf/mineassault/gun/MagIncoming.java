package com.wf.mineassault.gun;

import com.wf.mineassault.pack.def.MagazineDef;

/** Magazine the running reload seats (local prediction of the server's pick). */
public record MagIncoming(MagazineDef def, int rounds) {
}
