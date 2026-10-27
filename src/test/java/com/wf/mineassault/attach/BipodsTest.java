package com.wf.mineassault.attach;

import com.wf.mineassault.anim.GunAnimator;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.item.AttachmentItem;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.Slot;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.wf.mineassault.attach.FitTest.CARBINE;
import static com.wf.mineassault.attach.FitTest.def;
import static com.wf.mineassault.attach.FitTest.state;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BipodsTest {
    private static GunState fitted() {
        AttachmentDef base = def("optic");
        AttachmentDef bipod = new AttachmentDef(base.id(), base.display(), Slot.BIPOD, base.modifiers(), null, null,
                false, false, base.massKg(), base.rear(), base.slots(), List.of(), null, null, true, null, List.of(),
                null, null, null);
        ((MappedRegistry<?>) BuiltInRegistries.ITEM).unfreeze();
        return state(Map.of(Slot.BIPOD, new Mount(Holder.direct(new AttachmentItem(bipod)), 0, 0, Map.of())));
    }

    @Test
    void fittedBipodAllowsTheRestAndDeploysOverItsOwnTime() {
        assertFalse(Bipods.has(CARBINE, state(Map.of())));
        GunState s = fitted();
        assertTrue(Bipods.fitted(s));
        assertTrue(Bipods.has(CARBINE, s));
        assertEquals(1 / (20 * Bipods.SECONDS), Bipods.step(CARBINE, s), 1e-6F);
        assertEquals(GunAnimator.bipodStep(CARBINE), Bipods.step(CARBINE, state(Map.of())), 1e-6F);
    }
}
