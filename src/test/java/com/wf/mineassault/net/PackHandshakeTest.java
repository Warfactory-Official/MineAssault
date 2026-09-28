package com.wf.mineassault.net;

import com.wf.mineassault.net.PackHandshake.Entry;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PackHandshakeTest {
    static final Entry A = new Entry("a", "11"), B = new Entry("b", "22");

    @Test
    void sameSetsPassInAnyOrder() {
        assertNull(PackHandshake.mismatch(List.of(A, B), List.of(B, A)));
        assertNull(PackHandshake.mismatch(List.of(), List.of()));
    }

    @Test
    void duplicateClientIdIsAMismatch() {
        String m = PackHandshake.mismatch(List.of(A), List.of(A, A, new Entry("c", "1"), new Entry("c", "1")));
        assertNotNull(m);
        assertTrue(m.contains("Different contents: a"), m);
        assertTrue(m.contains("Not on the server: c\n"), m);
    }

    @Test
    void namesEveryDifference() {
        String m = PackHandshake.mismatch(List.of(A, B), List.of(new Entry("b", "99"), new Entry("c", "33")));
        assertNotNull(m);
        assertTrue(m.contains("Missing: a"), m);
        assertTrue(m.contains("Different contents: b"), m);
        assertTrue(m.contains("Not on the server: c"), m);
        assertTrue(m.contains("mineassault/packs"), m);
    }
}
