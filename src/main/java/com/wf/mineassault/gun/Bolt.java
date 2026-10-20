package com.wf.mineassault.gun;

import com.wf.mineassault.pack.def.Named;

/**
 * {@code SPENT}: fired case in the chamber; {@code action: manual} needs a cycle. {@code JAMMED}: stoppage, cleared by
 * {@code unjam} (closed: chambered round lost; open: top feed round lost).
 */
public enum Bolt implements Named {
    READY("ready"), SPENT("spent"), JAMMED("jammed");

    private final String key;

    Bolt(String key) {
        this.key = key;
    }

    @Override
    public String key() {
        return key;
    }
}
