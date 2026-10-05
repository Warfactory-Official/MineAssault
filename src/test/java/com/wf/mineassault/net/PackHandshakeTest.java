package com.wf.mineassault.net;

import com.wf.mineassault.net.PackHandshake.Entry;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PackHandshakeTest {
    static final Entry A = new Entry("a", "11", ""), B = new Entry("b", "22", "");

    @Test
    void sameSetsPassInAnyOrder() {
        assertNull(PackHandshake.mismatch(List.of(A, B), List.of(B, A)));
        assertNull(PackHandshake.mismatch(List.of(), List.of()));
    }

    @Test
    void duplicateClientIdIsAMismatch() {
        Entry c = new Entry("c", "1", "");
        String m = PackHandshake.mismatch(List.of(A), List.of(A, A, c, c));
        assertNotNull(m);
        assertTrue(m.contains("Different contents: a"), m);
        assertTrue(m.contains("Not on the server: c\n"), m);
    }

    @Test
    void namesEveryDifference() {
        String m = PackHandshake.mismatch(List.of(A, B),
                List.of(new Entry("b", "99", ""), new Entry("c", "33", "")));
        assertNotNull(m);
        assertTrue(m.contains("Missing: a"), m);
        assertTrue(m.contains("Different contents: b"), m);
        assertTrue(m.contains("Not on the server: c"), m);
        assertTrue(m.contains("mineassault/packs"), m);
        assertFalse(m.contains("mod jars"), m);
    }

    @Test
    void jarPackDifferenceNamesTheMod() {
        Entry jar = new Entry("jar", "11", "addon");
        String m = PackHandshake.mismatch(List.of(jar), List.of(new Entry("jar", "12", "addon")));
        assertNotNull(m);
        assertTrue(m.contains("From mod jars: jar (mod addon)."), m);
        assertFalse(m.contains("mineassault/packs"), m);
        m = PackHandshake.mismatch(List.of(jar, A), List.of());
        assertTrue(m.contains("Missing: jar, a") && m.contains("From mod jars: jar (mod addon)."), m);
        assertTrue(m.contains("mineassault/packs"), m);
    }
}
